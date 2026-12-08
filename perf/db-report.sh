#!/usr/bin/env bash
#
# パフォーマンステストの DB（fitlog_perf）の、SQL の速さを見る（docs/performance-test-plan.md「7. 見る値と記録」）。
#
# 使い方（リポジトリの直下で）:
#   perf/db-report.sh reset         pg_stat_statements の集計を空にする（シナリオを流す直前に実行する）
#   perf/db-report.sh top [件数]    合計時間の長い SQL を順に出す（既定は 10 件。シナリオを流したあとに実行する）
#   perf/db-report.sh explain-on [ミリ秒]  これより遅い SQL の実行計画（EXPLAIN (ANALYZE, BUFFERS) と同じもの）を、
#                                    PostgreSQL のログに出すようにする（auto_explain。既定は 20ms）。バックエンドを起動し直すと効く
#   perf/db-report.sh explain-off   実行計画をログに出すのをやめる（これもバックエンドを起動し直すと効く）
#   perf/db-report.sh explain-log [分]  直近の何分（既定 15）のログから、実行計画を出す
#
# 実行計画は、アプリ（jOOQ）が実際に流した SQL を、実際の値のまま出す（手で書き写した SQL だとずれるため）。
# 計画を取る間はすべての SQL の時間を細かく測るので遅くなる。負荷の数値を測るときは explain-off にしておく。
# AWS の RDS には perf/aws-db.sh（reset・top）を使う。実行計画は、perf_test = true のあいだ RDS のログに出る。

set -euo pipefail

ROOT_DIR="$(cd "$(dirname "$0")/.." && pwd)"
DB_NAME="fitlog_perf"

psql_perf() {
  docker compose -f "$ROOT_DIR/docker-compose.yml" exec -T postgres \
    sh -c 'psql -U "$POSTGRES_USER" -d "$0" -v ON_ERROR_STOP=1 "$@"' "$DB_NAME" "$@"
}

case "${1:-}" in
  reset)
    psql_perf -q -c "SELECT pg_stat_statements_reset()" >/dev/null
    echo "pg_stat_statements の集計を空にした"
    ;;
  top)
    limit="${2:-10}"
    # 改行と連続する空白を詰めて、SQL を1行で読めるようにする
    psql_perf -P pager=off -c "
      SELECT calls AS \"回数\",
             round(total_exec_time::numeric, 1) AS \"合計(ms)\",
             round(mean_exec_time::numeric, 2) AS \"平均(ms)\",
             round(max_exec_time::numeric, 1) AS \"最大(ms)\",
             rows AS \"行数\",
             left(regexp_replace(query, '\s+', ' ', 'g'), 160) AS \"SQL\"
        FROM pg_stat_statements
       WHERE dbid = (SELECT oid FROM pg_database WHERE datname = '$DB_NAME')
         AND query NOT ILIKE '%pg_stat_statements%'
       ORDER BY total_exec_time DESC
       LIMIT $limit"
    ;;
  explain-on)
    ms="${2:-20}"
    # 新しくつないだセッションから効く（fitlog_perf だけ。開発用の DB には効かない）
    psql_perf -q -c "ALTER DATABASE $DB_NAME SET session_preload_libraries = 'auto_explain'" \
      -c "ALTER DATABASE $DB_NAME SET auto_explain.log_min_duration = '${ms}ms'" \
      -c "ALTER DATABASE $DB_NAME SET auto_explain.log_analyze = on" \
      -c "ALTER DATABASE $DB_NAME SET auto_explain.log_buffers = on"
    echo "${ms}ms より遅い SQL の実行計画をログに出す。バックエンドを起動し直してから流す"
    ;;
  explain-off)
    psql_perf -q -c "ALTER DATABASE $DB_NAME RESET ALL"
    echo "実行計画をログに出すのをやめた。バックエンドを起動し直すと効く"
    ;;
  explain-log)
    docker compose -f "$ROOT_DIR/docker-compose.yml" logs --no-log-prefix --since "${2:-15}m" postgres \
      | awk '/duration: .* plan:/ { p = 1 } /^[0-9][0-9][0-9][0-9]-[0-9][0-9]-[0-9][0-9] / && !/plan:/ { p = 0 } p'
    ;;
  *)
    sed -n '5,10p' "$0" | sed 's/^# \{0,1\}//' >&2
    exit 1
    ;;
esac
