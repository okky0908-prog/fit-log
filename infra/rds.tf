# --- RDS（PostgreSQL 17）---
# インターネットに公開せず、API（Fargate のタスク）と、パフォーマンステストの一度きりのタスク（perf.tf）からだけ接続する。
# テーブルは Spring Boot の起動時に Flyway が作る。日本語の部分一致検索の pg_bigm も、Flyway の V1 が CREATE EXTENSION する
# （RDS for PostgreSQL 17 は pg_bigm を使える。管理者ユーザー（rds_superuser）なら作れる）

# DB サブネットグループは（シングル AZ でも）異なる AZ の複数のサブネットが必要
resource "aws_db_subnet_group" "this" {
  name       = "${var.project_name}-db-subnet-group"
  subnet_ids = data.aws_subnets.default.ids

  tags = {
    Name = "${var.project_name}-db-subnet-group"
  }
}

# パラメータグループ。既定のものとの違いは、SQL の集計（pg_stat_statements）と遅い SQL の実行計画（auto_explain）を
# 読み込んでおくことだけ（docs/performance-test-plan.md の SQL の分析に使う）。
# 読み込む拡張（shared_preload_libraries）は再起動しないと変わらないので、作るときから入れておく。
# 実行計画をログに出すかどうか（auto_explain.log_min_duration）は再起動なしで変わるので、perf_test のときだけ出す
resource "aws_db_parameter_group" "this" {
  name        = "${var.project_name}-postgres17"
  family      = "postgres17"
  description = "FIT LOG: pg_stat_statements and auto_explain"

  parameter {
    name         = "shared_preload_libraries"
    value        = "pg_stat_statements,auto_explain"
    apply_method = "pending-reboot"
  }

  # この時間（ミリ秒）より遅い SQL の実行計画を、RDS のログ（CloudWatch Logs）に出す。-1 は出さない
  parameter {
    name  = "auto_explain.log_min_duration"
    value = var.perf_test ? "100" : "-1"
  }

  # 実際の件数・時間と、読んだページの数も出す（手元の perf/db-report.sh explain-on と同じ）
  parameter {
    name  = "auto_explain.log_analyze"
    value = "1"
  }

  parameter {
    name  = "auto_explain.log_buffers"
    value = "1"
  }

  tags = {
    Name = "${var.project_name}-postgres17"
  }
}

# RDS のログ（PostgreSQL のログ。auto_explain の実行計画もここに出る）。
# RDS が自分で作ると、ずっと消えない設定になるので、先に作って残す日数を決めておく
resource "aws_cloudwatch_log_group" "rds" {
  name              = "/aws/rds/instance/${var.project_name}-db/postgresql"
  retention_in_days = var.log_retention_days
}

resource "aws_db_instance" "this" {
  identifier     = "${var.project_name}-db"
  engine         = "postgres"
  engine_version = "17"

  instance_class    = var.rds_instance_class
  allocated_storage = 20
  storage_type      = "gp3"
  storage_encrypted = true

  db_name  = var.db_name
  username = var.db_username
  password = var.db_password

  parameter_group_name            = aws_db_parameter_group.this.name
  enabled_cloudwatch_logs_exports = ["postgresql"]

  db_subnet_group_name   = aws_db_subnet_group.this.name
  vpc_security_group_ids = [aws_security_group.rds.id]
  publicly_accessible    = false
  multi_az               = false
  # API（Fargate）と同じアベイラビリティゾーンに置く（AZ をまたぐ通信の料金と遅れを避ける）
  availability_zone = local.primary_az

  # 自動バックアップを取り、残す日数の間の好きな時刻に戻せるようにする（docs/quality-check-before-aws.md 2-2）。
  # バックアップの保存は、DB の割り当て（20GB）までは無料。取る時刻は日本時間の 2:00〜2:30（UTC で指定する）にし、
  # 毎日 4:00 の掃除（DailyCleanupJob）と重ねない。
  # マイグレーションを当てる前には、これとは別に手でスナップショットを取る（docs/database.md「本番に載せたあとのマイグレーションの確かめ方」）。
  # 学習用の環境のため、削除のときの最終スナップショットは残さない（terraform destroy で自動バックアップも消える。
  # データを残したいときは、destroy の前に手でスナップショットを取る。docs/infrastructure.md「消す」）
  backup_retention_period = var.rds_backup_retention_days
  backup_window           = "17:00-17:30"
  # 自動の更新（マイナーバージョンなど）は、バックアップと重ならない日曜の日本時間 3:00〜3:30 に
  maintenance_window  = "sun:18:00-sun:18:30"
  skip_final_snapshot = true
  deletion_protection = false
  apply_immediately   = true

  depends_on = [aws_cloudwatch_log_group.rds]

  tags = {
    Name = "${var.project_name}-db"
  }
}
