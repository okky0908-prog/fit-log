#!/usr/bin/env bash
#
# パフォーマンステスト専用の DB（fitlog_perf）を作り直し、テストデータを入れる（docs/performance-test-plan.md「4. テストデータ」）。
#
# - docker compose の PostgreSQL の中に fitlog_perf を作る（開発用の fitlog には触らない）
# - 毎回 DB ごと作り直す。全部の表を TRUNCATE すると、マイグレーションで入れた最初から用意された種目も消えてしまうため
# - テーブルは Flyway（Docker イメージ）で作る。バックエンドと同じマイグレーションのファイルを使う
# - データは perf/data/seed.sql で入れる
#
# 使い方（リポジトリの直下で。docker compose の postgres を起動しておく）:
#   perf/setup-db.sh base   基準の規模（ユーザー 300）
#   perf/setup-db.sh x10    10倍の規模（ユーザー 3,000）
#
# ログインは perf00001@example.com 〜（パスワードは password123）。
# バックエンドを fitlog_perf につなぐには、環境変数 POSTGRES_DB=fitlog_perf を付けて起動する（.env より環境変数が優先される）。
# 作り直すときは、fitlog_perf につないでいるバックエンドを止めなくてよい（接続を切ってから消す）。

set -euo pipefail

ROOT_DIR="$(cd "$(dirname "$0")/.." && pwd)"
DB_NAME="fitlog_perf"
# バックエンドの Flyway（spring-boot-starter-flyway が使う flyway-core）と同じ版にする。
# Spring Boot を上げて Flyway の版が変わったら、ここも合わせる
# （cd backend && ./gradlew dependencyInsight --dependency flyway-core --configuration runtimeClasspath）
FLYWAY_IMAGE="flyway/flyway:12.4.0"

usage() {
  sed -n '10,12p' "$0" | sed 's/^# //' >&2
  exit 1
}

# 規模ごとの値（docs/performance-test-plan.md「4. テストデータ」の表）。
#   users        ユーザー数
#   heavy_users  よく使う人の数（perf00001〜。1年に約300件の記録。perf00001 だけは3年分）
#   follows      1人がランダムにフォローする人数（重なりは捨てるので、実際は少し減る）
case "${1:-}" in
  base) SEED_VARS=(-v users=300 -v heavy_users=30 -v follows=30) ;;
  x10) SEED_VARS=(-v users=3000 -v heavy_users=300 -v follows=30) ;;
  *) usage ;;
esac

compose() {
  docker compose -f "$ROOT_DIR/docker-compose.yml" "$@"
}

container_id="$(compose ps -q postgres)"
if [ -z "$container_id" ]; then
  echo "エラー: docker compose の postgres が起動していません（docker compose up -d --wait postgres）" >&2
  exit 1
fi

# 接続のユーザー名・パスワードは、コンテナに渡した値（.env の POSTGRES_USER・POSTGRES_PASSWORD）をそのまま使う
pg_user="$(compose exec -T postgres printenv POSTGRES_USER)"
pg_password="$(compose exec -T postgres printenv POSTGRES_PASSWORD)"

psql_in() {
  compose exec -T postgres psql -U "$pg_user" -v ON_ERROR_STOP=1 "$@"
}

if [ "$(psql_in -d postgres -Atc "SHOW shared_preload_libraries")" != "pg_stat_statements" ]; then
  echo "エラー: PostgreSQL が pg_stat_statements を読み込んでいません。docker-compose.yml の設定で起動し直してください（docker compose up -d --wait postgres）" >&2
  exit 1
fi

echo "== 1. DB（${DB_NAME}）を作り直す"
# つないでいるバックエンドがあっても、接続を切ってから消す（WITH (FORCE)）
psql_in -d postgres -q -c "DROP DATABASE IF EXISTS $DB_NAME WITH (FORCE)"
psql_in -d postgres -q -c "CREATE DATABASE $DB_NAME"
# SQL ごとの実行時間を集計する拡張（perf/db-report.sh top で見る）
psql_in -d "$DB_NAME" -q -c "CREATE EXTENSION pg_stat_statements"

echo "== 2. テーブルを作る（Flyway）"
# Flyway のコンテナを postgres と同じネットワークにつなぎ、サービス名（postgres）で接続する
network="$(docker inspect -f '{{range $name, $_ := .NetworkSettings.Networks}}{{$name}}{{end}}' "$container_id")"
docker run --rm \
  --network "$network" \
  -v "$ROOT_DIR/backend/src/main/resources/db/migration:/migrations:ro" \
  -e FLYWAY_LOCATIONS="filesystem:/migrations" \
  -e FLYWAY_URL="jdbc:postgresql://postgres:5432/$DB_NAME" \
  -e FLYWAY_USER="$pg_user" \
  -e FLYWAY_PASSWORD="$pg_password" \
  "$FLYWAY_IMAGE" -q migrate

echo "== 3. データを入れる（${1}）"
start=$SECONDS
psql_in -d "$DB_NAME" "${SEED_VARS[@]}" < "$ROOT_DIR/perf/data/seed.sql"
echo "（データを入れるのにかかった時間：$((SECONDS - start))秒）"

echo "完了。バックエンドは POSTGRES_DB=${DB_NAME} を付けて起動する"
