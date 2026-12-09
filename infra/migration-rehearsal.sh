#!/bin/bash
#
# すでにある行に影響するマイグレーションを、本番のデータで当ててみる（docs/database.md「本番に載せたあとのマイグレーションの確かめ方」）。
# 本番の DB のスナップショットから一時的な DB（<project_name>-rehearsal）を作り、新しい版のアプリのマイグレーションを当てて、
# 確かめの SQL を流し、終わったら消す。どれも AWS の中で行い、本番のデータは手元に持ち出さない。
#
# 使い方（リポジトリの直下で。terraform apply が済み、手元の terraform output が読めること）:
#   infra/migration-rehearsal.sh start      本番の DB のスナップショットを取り、そこから一時的な DB を作る（15〜20分）
#   infra/migration-rehearsal.sh migrate    手元の版のイメージを作り、一時的な DB にマイグレーションを当てる（2〜5分）
#   infra/migration-rehearsal.sh sql "<SQL>" 一時的な DB に SQL を流す（合わない行の件数を数える SQL。行の中身は出さない）
#   infra/migration-rehearsal.sh cleanup    一時的な DB と、start で取ったスナップショットを消す（2〜10分）
#   infra/migration-rehearsal.sh backup     当てる直前に、本番の DB のスナップショットを取る（手順 4。3分ほど。消さずに残す）
#
# 一時的な DB は Terraform では管理しないので、terraform destroy では消えない。確かめ終わったら必ず cleanup する
# （動いているあいだは、本番の DB と同じ料金がかかる）。
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "${SCRIPT_DIR}/.." && pwd)"

tfout() {
  terraform -chdir="${SCRIPT_DIR}" output -raw "$1"
}

usage() {
  sed -n '7,12p' "$0" | sed 's/^# \{0,1\}//' >&2
  exit 1
}

REGION="$(tfout aws_region)"
PROJECT="$(tfout project_name)"
SOURCE_DB="$(tfout rds_instance_identifier)"
REHEARSAL_DB="${PROJECT}-rehearsal"
# start で取るスナップショットの名前の始まり（cleanup で消す）。backup で取るもの（${PROJECT}-before-migration-…）とは分ける
REHEARSAL_SNAPSHOT_PREFIX="${PROJECT}-rehearsal-"

rds() {
  aws rds --region "${REGION}" "$@"
}

# 一時的な DB があれば、その状態（available など）を返す。なければ空
rehearsal_status() {
  rds describe-db-instances --db-instance-identifier "${REHEARSAL_DB}" \
    --query 'DBInstances[0].DBInstanceStatus' --output text 2> /dev/null || true
}

rehearsal_address() {
  local status
  status="$(rehearsal_status)"
  if [ "${status}" != "available" ]; then
    echo "エラー: 一時的な DB（${REHEARSAL_DB}）が使える状態ではありません（状態: ${status:-ない}）。先に start してください" >&2
    exit 1
  fi
  rds describe-db-instances --db-instance-identifier "${REHEARSAL_DB}" --query 'DBInstances[0].Endpoint.Address' --output text
}

# 一度きりのタスクを動かし、終わるまで待ってログを表示する。終了コードが 0 でなければ失敗にする
#   $1: タスクの定義  $2: コンテナの名前  $3: ログのストリームの始まり  $4: 上書き（containerOverrides の1つ分の JSON）
run_task() {
  local task_def="$1" container="$2" stream_prefix="$3" container_override="$4"
  local cluster network log_group overrides task_arn task_id exit_code
  cluster="$(tfout ecs_cluster_name)"
  # API・パフォーマンステストのタスクと同じサブネットとセキュリティグループ（RDS は API のセキュリティグループからだけ受け付ける）
  network="$(tfout perf_db_network)"
  log_group="$(tfout backend_log_group)"

  overrides="$(jq -nc --argjson c "${container_override}" '{containerOverrides: [$c]}')"
  # ECS の上書き（overrides）は 8,192 文字まで
  if [ "${#overrides}" -gt 8192 ]; then
    echo "エラー: タスクに渡す内容が長すぎます（${#overrides} 文字。上限 8,192）" >&2
    exit 1
  fi

  task_arn="$(aws ecs run-task --region "${REGION}" --cluster "${cluster}" --task-definition "${task_def}" \
    --launch-type FARGATE --network-configuration "${network}" --overrides "${overrides}" \
    --query 'tasks[0].taskArn' --output text)"
  task_id="${task_arn##*/}"
  echo "    （タスク ${task_id} を動かしている。起動から終わるまで1〜数分）" >&2
  aws ecs wait tasks-stopped --region "${REGION}" --cluster "${cluster}" --tasks "${task_arn}"

  exit_code="$(aws ecs describe-tasks --region "${REGION}" --cluster "${cluster}" --tasks "${task_arn}" \
    --query 'tasks[0].containers[0].exitCode' --output text)"
  # API のログは1行1つの JSON（ECS 形式）なので、レベルとメッセージだけにする。psql の出力はそのまま出す
  aws logs filter-log-events --region "${REGION}" --log-group-name "${log_group}" \
    --log-stream-names "${stream_prefix}/${container}/${task_id}" --query 'events[].message' --output json \
    | jq -r '.[] | ((fromjson | "\(.log.level) \(.message)")? // .)'
  if [ "${exit_code}" != "0" ]; then
    echo "エラー: タスクが失敗した（終了コード: ${exit_code}）。止まった理由:" >&2
    aws ecs describe-tasks --region "${REGION}" --cluster "${cluster}" --tasks "${task_arn}" \
      --query 'tasks[0].[stoppedReason,containers[0].reason]' --output text >&2
    exit 1
  fi
}

case "${1:-}" in
  start)
    if [ -n "$(rehearsal_status)" ]; then
      echo "エラー: 一時的な DB（${REHEARSAL_DB}）がすでにあります。前回のものを cleanup してから始めてください" >&2
      exit 1
    fi
    snapshot="${REHEARSAL_SNAPSHOT_PREFIX}$(date +%Y%m%d-%H%M%S)"
    echo "==> 本番の DB（${SOURCE_DB}）のスナップショットを取る（${snapshot}）"
    rds create-db-snapshot --db-instance-identifier "${SOURCE_DB}" --db-snapshot-identifier "${snapshot}" > /dev/null
    rds wait db-snapshot-available --db-snapshot-identifier "${snapshot}"

    echo "==> スナップショットから、一時的な DB（${REHEARSAL_DB}）を作る"
    # 大きさ・置き場所・パラメータグループ・セキュリティグループは、本番の DB と同じにする（当てるのにかかる時間を本番に近づけるため）
    read -r class subnet_group param_group security_group az <<< "$(rds describe-db-instances --db-instance-identifier "${SOURCE_DB}" \
      --query 'DBInstances[0].[DBInstanceClass, DBSubnetGroup.DBSubnetGroupName, DBParameterGroups[0].DBParameterGroupName, VpcSecurityGroups[0].VpcSecurityGroupId, AvailabilityZone]' \
      --output text)"
    rds restore-db-instance-from-db-snapshot --db-instance-identifier "${REHEARSAL_DB}" --db-snapshot-identifier "${snapshot}" \
      --db-instance-class "${class}" --db-subnet-group-name "${subnet_group}" --db-parameter-group-name "${param_group}" \
      --vpc-security-group-ids "${security_group}" --availability-zone "${az}" \
      --no-multi-az --no-publicly-accessible --no-deletion-protection \
      --tags "Key=Name,Value=${REHEARSAL_DB}" > /dev/null
    rds wait db-instance-available --db-instance-identifier "${REHEARSAL_DB}"
    echo "==> 完了。次は infra/migration-rehearsal.sh migrate（終わったら必ず cleanup する）"
    ;;

  migrate)
    address="$(rehearsal_address)"
    ecr_url="$(tfout ecr_repository_url)"
    task_def="$(tfout migration_rehearsal_task_definition)"
    app_version="$(git -C "${REPO_ROOT}" rev-parse --short HEAD)$(git -C "${REPO_ROOT}" diff --quiet HEAD || echo '-dirty')"
    # イメージの CPU の種類は、タスク定義（Terraform の backend_cpu_architecture）と合わせる
    case "$(aws ecs describe-task-definition --region "${REGION}" --task-definition "${task_def}" \
      --query 'taskDefinition.runtimePlatform.cpuArchitecture' --output text)" in
      ARM64) platform="linux/arm64" ;;
      X86_64) platform="linux/amd64" ;;
      *) echo "エラー: タスク定義の CPU の種類が読み取れませんでした" >&2; exit 1 ;;
    esac

    echo "==> 手元の版（${app_version}）のイメージを作り、:rehearsal のタグで ECR へ送る（:latest は変えない）"
    # 作り方は infra/deploy.sh と同じ（マイグレーションを当てるだけなので、脆弱性のスキャンは待たない）
    # ビルドの出力（jOOQ のコード生成の警告など）は出さない。失敗したときのエラーは標準エラーに出る
    (cd "${REPO_ROOT}/backend" && ./gradlew --quiet clean bootJar > /dev/null)
    docker build --quiet --pull --provenance=false --sbom=false --platform "${platform}" \
      --build-arg "APP_VERSION=${app_version}" -t "${ecr_url}:rehearsal" "${REPO_ROOT}/backend" > /dev/null
    aws ecr get-login-password --region "${REGION}" | docker login --username AWS --password-stdin "${ecr_url%%/*}" > /dev/null
    docker push --quiet "${ecr_url}:rehearsal" > /dev/null

    echo "==> 一時的な DB にマイグレーションを当てる（Flyway が当て終えたら、アプリは終了する）"
    # 当てた数とかかった時間は、Flyway のログ（Successfully applied … (execution time …)）に出る
    run_task "${task_def}" backend rehearsal \
      "$(jq -nc --arg host "${address}" '{name: "backend", environment: [{name: "DB_HOST", value: $host}]}')"
    echo "==> 完了。合わない行がないかを sql で確かめる"
    ;;

  sql)
    [ -n "${2:-}" ] || usage
    address="$(rehearsal_address)"
    # psql の一度きりのタスク（infra/perf.tf）の、つなぐ先を一時的な DB の本番の DB 名に変えて使う。
    # SQL は引用符の扱いを避けるため、環境変数で渡す
    run_task "$(tfout perf_db_task_definition)" psql perf-db \
      "$(jq -nc --arg host "${address}" --arg db "$(tfout db_name)" --arg sql "$2" \
        '{name: "psql", command: ["psql -v ON_ERROR_STOP=1 -P pager=off -c \"$SQL\""],
          environment: [{name: "PGHOST", value: $host}, {name: "PGDATABASE", value: $db}, {name: "SQL", value: $sql}]}')"
    ;;

  cleanup)
    if [ -n "$(rehearsal_status)" ]; then
      echo "==> 一時的な DB（${REHEARSAL_DB}）を消す"
      rds delete-db-instance --db-instance-identifier "${REHEARSAL_DB}" --skip-final-snapshot --delete-automated-backups > /dev/null 2>&1 \
        || true # すでに消している途中なら、終わるのを待つだけにする
      rds wait db-instance-deleted --db-instance-identifier "${REHEARSAL_DB}"
    else
      echo "==> 一時的な DB はない"
    fi
    for snapshot in $(rds describe-db-snapshots --db-instance-identifier "${SOURCE_DB}" --snapshot-type manual \
      --query "DBSnapshots[?starts_with(DBSnapshotIdentifier, '${REHEARSAL_SNAPSHOT_PREFIX}')].DBSnapshotIdentifier" --output text); do
      echo "==> スナップショット ${snapshot} を消す"
      rds delete-db-snapshot --db-snapshot-identifier "${snapshot}" > /dev/null
    done
    echo "==> 完了"
    ;;

  backup)
    snapshot="${PROJECT}-before-migration-$(date +%Y%m%d-%H%M%S)"
    echo "==> 本番の DB（${SOURCE_DB}）のスナップショットを取る（${snapshot}）"
    rds create-db-snapshot --db-instance-identifier "${SOURCE_DB}" --db-snapshot-identifier "${snapshot}" > /dev/null
    rds wait db-snapshot-available --db-snapshot-identifier "${snapshot}"
    echo "==> 完了。デプロイ（infra/deploy.sh）して、問題がなければあとで消す（保存の料金がかかる）:"
    echo "    aws rds delete-db-snapshot --region ${REGION} --db-snapshot-identifier ${snapshot}"
    ;;

  *)
    usage
    ;;
esac
