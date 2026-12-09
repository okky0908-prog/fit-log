#!/usr/bin/env bash
#
# AWS の RDS の中の、パフォーマンステスト専用の DB（fitlog_perf）を操作する（docs/performance-test-plan.md「AWS での手順」）。
# RDS は VPC の中にあり手元から届かないので、一度きりの ECS のタスク（infra/perf.tf の fitlog-perf-db。postgres:17 の psql）を
# VPC の中で動かし、終わるのを待って、出力（CloudWatch Logs）を表示する。
#
# 使い方（リポジトリの直下で。terraform apply が済み、手元の terraform output が読めること）:
#   perf/aws-db.sh create          fitlog_perf を作り直す（中身は空。テーブルは API を perf_test = true でつなぐと Flyway が作る）
#   perf/aws-db.sh seed base|x10   テストデータを入れる（テーブルを作ったあと。perf/data/seed.sql）
#   perf/aws-db.sh reset           pg_stat_statements の集計を空にする（シナリオを流す直前に）
#   perf/aws-db.sh top [件数]      合計時間の長い SQL を順に出す（既定 10 件。シナリオを流したあとに）
#   perf/aws-db.sh drop            fitlog_perf を消す（測り終えて、API を perf_test = false で本番の DB に戻したあと）
#
# 遅い SQL の実行計画は、perf_test = true のあいだ RDS のログに出る（auto_explain。100ms より遅いもの。infra/rds.tf）。
# 見るときは terraform output rds_log_group のロググループを CloudWatch Logs で検索する。
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "$0")/.." && pwd)"
DB_NAME="fitlog_perf"

tf_output() {
  terraform -chdir="$ROOT_DIR/infra" output -raw "$1"
}

usage() {
  sed -n '7,12p' "$0" | sed 's/^# \{0,1\}//' >&2
  exit 1
}

# 一度きりのタスクで sh -c "<スクリプト>" を動かし、終わるまで待って出力を表示する。終了コードはタスクの終了コードにする
run_in_vpc() {
  local script="$1" region cluster task_def network log_group overrides task_arn task_id exit_code
  region="$(tf_output aws_region)"
  cluster="$(tf_output ecs_cluster_name)"
  task_def="$(tf_output perf_db_task_definition)"
  network="$(tf_output perf_db_network)"
  log_group="$(tf_output backend_log_group)"

  # ECS の上書き（overrides）は 8,192 文字まで
  overrides="$(jq -nc --arg s "$script" '{containerOverrides: [{name: "psql", command: [$s]}]}')"
  if [ "${#overrides}" -gt 8192 ]; then
    echo "エラー: タスクに渡すスクリプトが長すぎます（${#overrides} 文字。上限 8,192）" >&2
    exit 1
  fi

  task_arn="$(aws ecs run-task --region "$region" --cluster "$cluster" --task-definition "$task_def" \
    --launch-type FARGATE --network-configuration "$network" --overrides "$overrides" \
    --query 'tasks[0].taskArn' --output text)"
  task_id="${task_arn##*/}"
  echo "（タスク ${task_id} を動かしている。起動から終わるまで1〜数分）" >&2
  aws ecs wait tasks-stopped --region "$region" --cluster "$cluster" --tasks "$task_arn"

  exit_code="$(aws ecs describe-tasks --region "$region" --cluster "$cluster" --tasks "$task_arn" \
    --query 'tasks[0].containers[0].exitCode' --output text)"
  # ログが CloudWatch に届くまで少しかかることがある
  aws logs filter-log-events --region "$region" --log-group-name "$log_group" \
    --log-stream-names "perf-db/psql/${task_id}" --query 'events[].message' --output text | tr '\t' '\n'
  if [ "$exit_code" != "0" ]; then
    echo "エラー: タスクが失敗した（終了コード: ${exit_code}）。止まった理由:" >&2
    aws ecs describe-tasks --region "$region" --cluster "$cluster" --tasks "$task_arn" \
      --query 'tasks[0].[stoppedReason,containers[0].reason]' --output text >&2
    exit 1
  fi
}

case "${1:-}" in
  create)
    # タスクの PGDATABASE は fitlog_perf なので、作り直しは postgres の DB につないで行う。
    # つないでいる API があっても、接続を切ってから消す（WITH (FORCE)）
    run_in_vpc "psql -d postgres -v ON_ERROR_STOP=1 -c 'DROP DATABASE IF EXISTS $DB_NAME WITH (FORCE)' -c 'CREATE DATABASE $DB_NAME' \
      && psql -v ON_ERROR_STOP=1 -c 'CREATE EXTENSION pg_stat_statements' && echo '$DB_NAME を作り直した'"
    ;;
  seed)
    case "${2:-}" in
      base) vars="-v users=300 -v heavy_users=30 -v follows=30" ;;
      x10) vars="-v users=3000 -v heavy_users=300 -v follows=30" ;;
      *) usage ;;
    esac
    # SQL はタスクの上書きの文字数の上限に収めるため、行ごとのコメントと空行を除いて gzip し、base64 で渡す
    payload="$(grep -v '^[[:space:]]*--' "$ROOT_DIR/perf/data/seed.sql" | grep -v '^[[:space:]]*$' | gzip -9 | base64 | tr -d '\n')"
    run_in_vpc "echo $payload | base64 -d | gunzip > /tmp/seed.sql && start=\$(date +%s) \
      && psql -v ON_ERROR_STOP=1 $vars -f /tmp/seed.sql && echo \"データを入れた（\$((\$(date +%s) - start))秒）\""
    ;;
  reset)
    run_in_vpc "psql -v ON_ERROR_STOP=1 -qAt -c 'SELECT pg_stat_statements_reset()' >/dev/null && echo 'pg_stat_statements の集計を空にした'"
    ;;
  top)
    limit="${2:-10}"
    sql="SELECT calls AS 回数, round(total_exec_time::numeric, 1) AS 合計ms, round(mean_exec_time::numeric, 2) AS 平均ms,
           round(max_exec_time::numeric, 1) AS 最大ms, rows AS 行数, left(regexp_replace(query, '\\s+', ' ', 'g'), 160) AS sql
      FROM pg_stat_statements
     WHERE dbid = (SELECT oid FROM pg_database WHERE datname = current_database())
       AND query NOT ILIKE '%pg_stat_statements%'
     ORDER BY total_exec_time DESC LIMIT $limit"
    run_in_vpc "psql -v ON_ERROR_STOP=1 -P pager=off -F ' | ' -A -c \"$sql\""
    ;;
  drop)
    run_in_vpc "psql -d postgres -v ON_ERROR_STOP=1 -c 'DROP DATABASE IF EXISTS $DB_NAME WITH (FORCE)' && echo '$DB_NAME を消した'"
    ;;
  *)
    usage
    ;;
esac
