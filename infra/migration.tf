# --- マイグレーションを本番のデータで当ててみる（docs/database.md「本番に載せたあとのマイグレーションの確かめ方」の手順 3）---
# 本番の DB のスナップショットから作った一時的な DB（infra/migration-rehearsal.sh が作って消す。Terraform では管理しない）に、
# 新しい版のアプリのマイグレーションを当てる一度きりのタスク。手順は docs/database.md に書く。
# このタスクの定義は、置いておくだけなら費用がかからないので、いつも作っておく

resource "aws_ecs_task_definition" "migration_rehearsal" {
  family                   = "${var.project_name}-migration-rehearsal"
  requires_compatibilities = ["FARGATE"]
  network_mode             = "awsvpc"
  cpu                      = var.backend_cpu
  memory                   = var.backend_memory
  # 秘密の値（DB のパスワード・JWT の署名鍵）を読む権限は、API の実行ロールと同じものを使う。
  # タスクロール（S3・SES を使う権限）は付けない。本番のデータのコピーを相手に、メールを送ったり画像を消したりしないため
  execution_role_arn = aws_iam_role.backend_execution.arn

  runtime_platform {
    operating_system_family = "LINUX"
    cpu_architecture        = var.backend_cpu_architecture
  }

  container_definitions = jsonencode([{
    name = "backend"
    # infra/migration-rehearsal.sh が、新しい版のイメージをこのタグで送る（:latest は本番の API が使うので変えない）
    image     = "${aws_ecr_repository.backend.repository_url}:rehearsal"
    essential = true

    # API と同じ設定で起動し、部品を作り終えた時点で終了する（Dockerfile の AOT キャッシュを作るときと同じ仕組み）。
    # Flyway は部品を作る途中でマイグレーションを当てるので、当て終わってから終了する。
    # Web のサーバー・毎日の掃除などの定期処理は、部品を作り終えたあとに動き出すので、動かない。
    # つなぐ DB（DB_HOST）は、一時的な DB の場所を run-task のときに渡す（渡し忘れたら localhost になり、どこにもつながらない）
    environment = [
      { name = "JAVA_TOOL_OPTIONS", value = "-Dspring.context.exit=onRefresh" },
      { name = "POSTGRES_PORT", value = tostring(aws_db_instance.this.port) },
      { name = "POSTGRES_DB", value = aws_db_instance.this.db_name },
      { name = "POSTGRES_USER", value = aws_db_instance.this.username },
      { name = "AWS_REGION", value = var.aws_region },
      { name = "S3_BUCKET", value = aws_s3_bucket.images.bucket },
      { name = "S3_REGION", value = var.aws_region },
      { name = "S3_ENDPOINT", value = "" },
      { name = "MAIL_TRANSPORT", value = "ses" },
      { name = "MAIL_FROM", value = var.mail_from },
      { name = "APP_BASE_URL", value = local.app_url },
    ]

    # スナップショットから作った DB は、もとの DB と同じパスワードになる
    secrets = [
      { name = "POSTGRES_PASSWORD", valueFrom = aws_ssm_parameter.db_password.arn },
      { name = "JWT_SECRET", valueFrom = local.jwt_secret_parameter_arn },
    ]

    logConfiguration = {
      logDriver = "awslogs"
      options = {
        awslogs-group         = aws_cloudwatch_log_group.backend.name
        awslogs-region        = var.aws_region
        awslogs-stream-prefix = "rehearsal"
      }
    }
  }])

  tags = {
    Name = "${var.project_name}-migration-rehearsal"
  }
}
