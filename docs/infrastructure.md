# インフラ構成：AWS へのデプロイ

[要件定義書](./requirements.md) の詳細ドキュメント。アプリを AWS 上に構築するときの構成と運用の考え方をまとめる。前回の SNS アプリの構成（CloudFront + S3 + 内部用の ALB + ECS Fargate + RDS）を土台にし、違うところは「SNS アプリとの違い」にまとめる。

> **ステータス：Terraform のコードあり・未構築**
> 構成は `infra/` の Terraform のコードを正とする。`terraform apply` はまだ行っていない（[README](../README.md) の「AWS へのデプロイ・パフォーマンステストの進め方」の 6 で行う）。構築する手順は「構築の手順」を参照。

**EC2（サーバー）は使わない**。画面は S3 と CloudFront で配り、API（Spring Boot）はコンテナにして ECS Fargate で動かす。OS の更新・SSH の鍵・サーバーの起動と停止の管理がいらない。

**学習目的の一時的な稼働**とする（[非機能要件「可用性・費用」](./non-functional-requirements.md#可用性費用)）。ふだんは手元で動かし、AWS は確かめる期間（デプロイの確認・パフォーマンステスト）だけ作って、終わったら `terraform destroy` で消す。

## SNS アプリとの違い

| 項目 | SNS アプリ | このアプリ | 理由 |
|---|---|---|---|
| 画像の配信 | CloudFront（画像用）で誰でも見られる | **CloudFront を使わない**。S3 は非公開のまま、API が閲覧を許したときだけ**署名付き URL**（期限つき）を発行し、ブラウザが S3 から直接読む | 公開範囲（自分のみ・フォロワー・全体）を画像の URL でも守るため（[技術スタック 3.9](./tech-stack.md#39-画像の閲覧制御--s3-の署名付き-url)） |
| メール | なし | **Amazon SES**（サンドボックス）。タスクロールの権限で送る | 確認メール・パスワードの再設定（[技術スタック 3.8](./tech-stack.md#38-メール--amazon-ses手元の開発テストは-mailpit)） |
| DB | RDS for PostgreSQL 17（既定のパラメータ） | RDS for PostgreSQL 17 ＋ **pg_bigm**。パラメータグループで `pg_stat_statements`・`auto_explain` を読み込む | 日本語の部分一致検索（pg_bigm）。パフォーマンステストで SQL を集計し、遅い SQL の実行計画を見るため |
| RDS のインスタンス | db.t3.micro・gp2 | **db.t4g.micro**（ARM）・**gp3** | 少し安い。どちらも無料利用枠の対象 |
| 監視のアラーム | `monitoring.tf`（DB の障害は `SERVICE_UNAVAILABLE` の件数で見る） | `monitoring.tf`。DB の障害は ERROR のログの件数で見て、メールの失敗（A13）を足した | このアプリでは DB の接続の失敗が 500 になるため。SES を使うため（[ログ・監視の運用方針 5.2](./observability.md#52-監視項目)） |

## 全体構成

```mermaid
flowchart LR
    Browser["ブラウザ（PC・スマホ）"]

    subgraph AWS["AWS 東京リージョン（ap-northeast-1）"]
        CF["CloudFront<br/>HTTPS の入口<br/>パスで振り分ける"]
        S3Front[("S3 バケット（画面）<br/>React のビルド結果<br/>非公開")]
        S3Img[("S3 バケット（画像）<br/>記録の画像・アイコン<br/>非公開")]
        SES["Amazon SES<br/>（サンドボックス）"]
        ECR[("ECR<br/>API のコンテナのイメージ")]
        SSM[("SSM パラメータストア<br/>DB のパスワード・JWT の署名鍵")]
        Logs[("CloudWatch Logs<br/>API・RDS のログ")]
        Alarms["CloudWatch のアラーム<br/>→ SNS → メール"]

        subgraph VPC["VPC（既定の VPC）"]
            subgraph Private["プライベートサブネット（ALB 用。インターネットへの経路なし）"]
                ALB["ALB（内部用）<br/>HTTP 80番<br/>CloudFront の VPC オリジンからだけ受け付ける"]
            end

            subgraph AZa["アベイラビリティゾーン a"]
                Task["ECS Fargate のタスク<br/>Spring Boot（API）8080番"]
                RDS[("RDS<br/>PostgreSQL 17 ＋ pg_bigm<br/>シングル AZ")]
            end
        end
    end

    Browser -->|"画面・API<br/>https://xxxx.cloudfront.net"| CF
    CF -->|"それ以外（画面）<br/>OAC で読み取り"| S3Front
    CF -->|"/api/*<br/>VPC オリジン（インターネットを通らない）"| ALB
    ALB -->|"8080番"| Task
    Task -->|"5432番<br/>VPC 内のみ"| RDS
    Task -->|"画像の保存・削除、署名付き URL の発行<br/>（タスクロール）"| S3Img
    Task -->|"メールの送信（タスクロール）"| SES
    Browser -->|"画像の表示<br/>署名付き URL（https://<バケット>.s3.ap-northeast-1.amazonaws.com/…）"| S3Img
    ECR -. "起動のときにイメージを取る" .-> Task
    SSM -. "起動のときに環境変数で渡す" .-> Task
    Task -. "ログ" .-> Logs
    RDS -. "ログ" .-> Logs
    Logs -. "ログから作るメトリクス" .-> Alarms
```

### リクエストの流れ

| リクエスト | 流れ |
|---|---|
| 画面（`/`・`/workouts/1` など） | ブラウザ → CloudFront → S3（画面）。画面の URL は CloudFront Functions で `/index.html` に書き換える |
| JS・CSS（`/assets/*`） | ブラウザ → CloudFront（キャッシュする）→ S3（画面） |
| API（`/api/...`） | ブラウザ → CloudFront → VPC オリジン → ALB（内部用）→ Fargate のタスク（Spring Boot）→ RDS |
| 画像のアップロード | ブラウザ → CloudFront → ALB → Spring Boot → S3（画像）（ブラウザから S3 へ直接は送らない。位置情報の確認などをサーバーで行うため） |
| 画像の表示 | API が返した署名付き URL で、ブラウザ → S3（画像）。CloudFront・API は通らない |
| メール | Spring Boot → SES → 宛先（サンドボックスでは確認済みのアドレスだけ） |

- 画面と API を **CloudFront のパスで振り分ける**（`/api/*` は ALB、それ以外は S3）。ブラウザからは1つのドメインに見えるため、CORS の設定はいらない
- React はページごとの URL（`/workouts/1` など）を画面の側で扱うため、S3 にそのファイルはない。CloudFront Functions（`infra/cloudfront_functions/spa_rewrite.js`）で、**URL の最後の部分に「.」がないもの**を `/index.html` に書き換える（`/assets/index-xxxx.js` などのファイルはそのまま）。ユーザー名には「.」が使えず（英数字と `_` だけ）、ほかの画面の URL にも「.」は入らないので、画面の URL とファイルを取り違えない。書き換えは `node --test infra/cloudfront_functions/*.test.mjs` で確かめる（CI でも動く）
  - CloudFront の「エラーのときに `index.html` を返す」設定は使わない。ディストリビューション全体にかかるので、API の 404・403 まで画面に置き換わってしまうため

### HTTPS

本アプリはログインがあり、パスワードと JWT を送る。また本番では、リフレッシュトークンの Cookie に Secure 属性を付ける（`REFRESH_TOKEN_COOKIE_SECURE=true`）ため、**HTTPS でないとログインの状態を保てない**。

独自ドメインを取らずに HTTPS にするため、**CloudFront を入口にする**。CloudFront の URL（`https://xxxx.cloudfront.net`）なら、CloudFront の証明書がそのまま使える（無料）。

| 区間 | 通信 |
|---|---|
| ブラウザ → CloudFront | HTTPS（HTTP で来たら HTTPS にリダイレクトする） |
| CloudFront → S3（画面） | HTTPS（OAC の署名付き） |
| CloudFront → ALB | HTTP。**VPC オリジン**で、インターネットを通らず、AWS の内部のネットワークで VPC の中の ALB（内部用）へ届く |
| ブラウザ → S3（画像） | HTTPS。署名付き URL は `https://` で作り、バケットのポリシーで HTTPS でない接続を断る |

- CloudFront は、API と `index.html` を**キャッシュしない**（`Managed-CachingDisabled`。API はログインした人ごとに中身が違う。`index.html` はデプロイしたらすぐ新しい版を返すため）。ファイル名にハッシュが付く `/assets/*`（Vite がビルドした JS・CSS）だけはキャッシュする（`Managed-CachingOptimized`）。そのため、デプロイのたびにキャッシュを消す（invalidation）必要はない
- **ブラウザのキャッシュ**（`Cache-Control`。`deploy.sh` が S3 に送るときに付ける）

  | ファイル | `Cache-Control` | 理由 |
  |---|---|---|
  | `/assets/*`（JS・CSS） | `public, max-age=31536000, immutable` | ファイル名に中身のハッシュが付き、中身が変わればファイル名も変わる。1年キャッシュし、変わっていないかを確かめにも来させない |
  | `index.html`（画面の URL も） | `no-cache` | デプロイしたらすぐ新しい版（新しい JS・CSS のファイル名）を読ませる。毎回、変わっていないかをサーバーに確かめる（変わっていなければ 304 で中身は送らない） |
  | そのほか | `public, max-age=86400` | ファイル名にハッシュがないので、1日にとどめる（今はない） |

  `aws s3 sync` は中身の同じファイルを送り直さず、`Cache-Control` を付け直せないので、`deploy.sh` は毎回 `aws s3 cp` で送る
- 画像の署名付き URL は、API が「1時間ごとの区切り」で同じ URL を返すので、同じ1時間の中ではブラウザのキャッシュが効く（[非機能要件「性能」](./non-functional-requirements.md#作りで守っている決まり)）
- `/api/*` では、ブラウザから届いたヘッダー・Cookie・検索条件を、すべてそのまま ALB に送る（`Managed-AllViewer`）。これを使わないと、CloudFront は GET の `Authorization` ヘッダー（アクセストークン）と Cookie（リフレッシュトークン）を取り除いてしまう
- 独自ドメインを取ったら、CloudFront に別名（`app.example.com`）と ACM の証明書を付ける（「今後の課題」）

#### VPC オリジン

CloudFront が VPC の中に**ネットワークの口（ENI）**を作り、そこから内部用の ALB へ届く（`aws_cloudfront_vpc_origin`）。ALB はプライベートサブネットにあり、公開 IP を持たないので、**インターネットからは届かない**（DNS 名もプライベート IP を返す）。

- CloudFront から ALB までは HTTP のまま（HTTPS にするには ALB に証明書が要り、独自ドメインが必要）。ただし、インターネットには出ない
- VPC オリジンは自分のアカウントの CloudFront だけが使える
- 前提：ALB を**プライベートサブネット**（インターネットゲートウェイへの経路がないサブネット）に置く。VPC にはインターネットゲートウェイが必要（既定の VPC にはある）。東京では、アベイラビリティゾーン `apne1-az3` は使えない
- 初めて VPC オリジンを作るとき、CloudFront がサービスにリンクされたロール（`AWSServiceRoleForCloudFrontVPCOrigin`）と、セキュリティグループ（`CloudFront-VPCOrigins-Service-SG`）を自動で作る。どちらも AWS が管理するので触らない（前回の SNS アプリの環境で作られたものが残っていれば、それを使う）
- VPC オリジンの作成・変更には 10〜15 分かかる

## 構成要素

| 要素 | 方針 | Terraform |
|---|---|---|
| リージョン | 東京（ap-northeast-1） | `main.tf` |
| ネットワーク | 既定の VPC を使う。Fargate と RDS は既定のサブネット（パブリック）に置く。ALB 用に**プライベートサブネットを2つ**（`172.31.128.0/24`・`172.31.129.0/24`。Fargate のいるアベイラビリティゾーンともう1つ）と、インターネットへの経路を持たないルートテーブルを作る。ALB と RDS はどちらも2つ以上のアベイラビリティゾーンのサブネットを指定する必要がある。RDS は既定のサブネットをすべて指定する | `main.tf`・`network.tf` |
| HTTPS の入口 | CloudFront（1つ）。オリジンは画面の S3 と ALB（VPC オリジン）の2つ | `cloudfront_app.tf` |
| 画面の配信 | S3 バケット（`fitlog-frontend-<アカウントID>`）。パブリックアクセスはすべてブロックし、CloudFront（OAC）からだけ読める。画面の URL の書き換えは CloudFront Functions | `frontend.tf` |
| ロードバランサー | ALB（内部用。プライベートサブネット）。リスナーは HTTP 80番。`/api/*` だけを API のターゲットグループ（ターゲットの種類は IP）へ送り、それ以外は 403。Fargate のタスクは入れ替えのたびに IP が変わるので、決まった名前で受け付ける入口として ALB を使う。ヘルスチェックは `GET /api/health` が 200 | `alb.tf` |
| API | ECS Fargate のタスク1つ（0.5 vCPU・1GB。CPU は ARM64）。Spring Boot の jar を、Java 25（Amazon Corretto 25）のコンテナで動かす（`backend/Dockerfile`）。root では動かさない | `ecs.tf` |
| コンテナのイメージ | ECR（`fitlog-backend`）。送ったときに脆弱性を調べる（基本スキャン。OS のパッケージを調べる）。`deploy.sh` はスキャンの終わりを待ち、**CRITICAL が1件でもあれば入れ替えずに止める**（`ALLOW_CRITICAL_VULNERABILITIES=1` で進める）。HIGH は一覧を出して知らせる。イメージはデプロイのたびにキャッシュなしで作り（`--pull --no-cache`）、Dockerfile で OS のパッケージを最新にする（`dnf upgrade --releasever=latest`。土台のイメージに修正版がまだ入っていないことがあるため。[品質確認 2-1](./quality-check-before-aws.md)）。Java のライブラリは基本スキャンでは調べない（調べるには拡張スキャン（Amazon Inspector。有料）が要る）。ライブラリの脆弱性は、GitHub の Dependabot が通知し、直すための PR を作る（`.github/dependabot.yml`。README「ライブラリの脆弱性・更新」）。イメージは来歴情報を付けずに作る（`docker build --provenance=false --sbom=false`。付けるとタグがイメージインデックスを指し、スキャンの結果をタグで引けないため）。古いイメージは5つまで残して消す | `ecs.tf`・`deploy.sh` |
| 秘密の値 | SSM パラメータストア（SecureString。標準のパラメータは無料）。DB のパスワードは Terraform が `terraform.tfvars` の値から作る。**JWT の署名鍵は `deploy.sh` が初回だけ作る**（Terraform の state にも手元にも値を残さない）。タスク定義の `secrets` で、起動のときに環境変数として渡す | `ecs.tf`・`deploy.sh` |
| ログ | CloudWatch Logs。API は `/ecs/fitlog-backend`、RDS（PostgreSQL のログ）は `/aws/rds/instance/fitlog-db/postgresql`。どちらも14日残す。API は本番で JSON（ECS）のログを出す（[ログ・監視の運用方針](./observability.md)） | `ecs.tf`・`rds.tf` |
| データベース | RDS for PostgreSQL 17（db.t4g.micro、20GB の gp3、シングル AZ。Fargate と同じアベイラビリティゾーン）。`publicly_accessible = false` でインターネットに公開しない。**自動バックアップを7日残す**（`rds_backup_retention_days`。日本時間の 2:00〜2:30 に取り、7日の間の好きな時刻に戻せる。DB の大きさまでの保存は無料）。pg_bigm は Flyway の V1 が `CREATE EXTENSION` する（管理者ユーザーは `rds_superuser` なので作れる） | `rds.tf` |
| DB のパラメータ | 専用のパラメータグループ（`fitlog-postgres17`）。`shared_preload_libraries` に `pg_stat_statements,auto_explain` を入れる（変えると再起動が要るので、作るときから入れる）。遅い SQL の実行計画をログに出すのは `perf_test = true` のときだけ（`auto_explain.log_min_duration` を 100ms。ふだんは -1 で出さない。再起動なしで変わる） | `rds.tf` |
| 画像の保存と配信 | S3 バケット（`fitlog-images-<アカウントID>`）。パブリックアクセスはすべてブロックし、HTTPS でない接続を断る。フォルダ（プレフィックス）は `workouts/`・`icons/`。**CloudFront は通さない**。閲覧は API が発行する署名付き URL だけ | `images.tf` |
| メール | Amazon SES（API v2）。送信元と確かめに使う宛先のアドレスを、ID として登録する（`ses_verified_emails`）。**サンドボックスのまま**使う（確認済みのアドレスにしか送れない。1日200通・1秒に1通まで。[非機能要件「メール」](./non-functional-requirements.md#メール)） | `mail.tf` |
| セキュリティのヘッダー | CloudFront のレスポンスヘッダーポリシー（下の「セキュリティのヘッダー」） | `security_headers.tf` |
| 請求アラート | AWS Budgets。月の予算（既定 30 ドル）を超えそう・80% を超えたらメールで知らせる | `budget.tf` |
| 監視のアラーム | CloudWatch Alarms。[ログ・監視の運用方針](./observability.md)の監視項目（5.2）を、ALB・ECS・RDS のメトリクスと、ログから作るメトリクス（メトリクスフィルター）で見る。P1・P2 は SNS のトピック（`fitlog-alerts`）からメールで知らせ、P3 は記録だけ（7.3） | `monitoring.tf` |
| パフォーマンステストの道具 | 一度きりの ECS のタスク（`postgres:17` の psql）のタスク定義。VPC の中の RDS に、パフォーマンステスト専用の DB `fitlog_perf` を作り、データを入れ、SQL の集計を取るために使う。変数 `perf_test = true` で apply すると、API を `fitlog_perf` につなぎ、Actuator の metrics を公開し、遅い SQL の実行計画を RDS のログに出す（既定は false。測り終えたら戻す）。DB の操作は `perf/aws-db.sh`。手順は [パフォーマンステスト計画書「AWS での手順」](./performance-test-plan.md#aws-での手順) | `perf.tf`・`ecs.tf`・`rds.tf` |
| マイグレーションの確かめ | 本番の DB のスナップショットから作った一時的な DB に、新しい版のマイグレーションを当てる一度きりのタスクの定義（API と同じイメージ・設定で起動し、部品を作り終えた時点で終了する。タスクロールは付けない）。一時的な DB は `infra/migration-rehearsal.sh` が作って消す（Terraform では管理しないので、destroy では消えない）。手順は [DB 設計「本番に載せたあとのマイグレーションの確かめ方」](./database.md#本番に載せたあとのマイグレーションの確かめ方) | `migration.tf` |
| 構築方法 | Terraform（`infra/` 配下）。構成の正確な内容はコードを正とする。state は手元に置く（Git には入れない） | |

### ECS のサービス

| 設定 | 値 | 理由 |
|---|---|---|
| タスクの数 | Terraform では 0 で作り、`deploy.sh` が 1 にする（`desired_count` は Terraform が戻さない） | 作った直後は、イメージと JWT の署名鍵がまだないため |
| 入れ替え | 新しいタスクが ALB のヘルスチェックに通ってから、古いタスクを止める（最小 100%・最大 200%） | デプロイの間も止まらないように |
| 失敗したとき | 新しいタスクが起動に失敗し続けたら、入れ替えをやめて前の版に戻す（デプロイのサーキットブレーカー） | 壊れた版で止まり続けないように |
| 起動の猶予 | 180秒（その間はヘルスチェックの失敗でタスクを止めない） | Spring Boot の起動（Flyway を含む）を待つため |
| 起動を速くする | **AOT キャッシュ**（Java 25）。イメージを作るときに一度アプリを試しに起動し（DB なし・Flyway なし・部品を作り終えた時点で終了）、読み込んだクラスの情報を `app.aot` に保存しておき、本番の起動で使う。jar は展開した形（`app.jar` と `lib/`）で入れる（`backend/Dockerfile`） | 前回の SNS アプリでは、0.5 vCPU で起動に 35〜41 秒かかっていたのが約 20 秒になった。手元（Mac）では、このアプリのイメージが 2.1 秒で起動した |
| GC | Serial GC を明示する（`-XX:+UseSerialGC`） | 0.5 vCPU・1GB では、Java が自動で Serial GC を選ぶ。AOT キャッシュを作るときと使うときで揃える必要があるので、明示する |
| 置く場所 | RDS と同じアベイラビリティゾーンのパブリックサブネット。公開 IP を付ける | ECR・SSM・S3・SES に接続するため。プライベートサブネットに置くと NAT ゲートウェイが必要になり、費用がかかる |
| コンテナに入る | ECS Exec（`aws ecs execute-command`。手元に Session Manager プラグインが必要） | SSH の代わり。調べものをするときに使う |

- タスクは1つだけにする。毎日の掃除（期限切れのトークンなどを消す。毎日 4:00）は、アプリの中のスケジューラーで動く。タスクを2つ以上にすると、それぞれのタスクで動く（同じ行を消すだけなので壊れはしないが、むだになる）

### セキュリティグループ

送信元は IP アドレスではなく、できるだけセキュリティグループ単位で絞る。**インターネットから直接受け付けるものはない**。

| 対象 | 受け付ける接続 |
|---|---|
| ALB | HTTP（80番）：**CloudFront からだけ**（AWS が管理するプレフィックスリスト `com.amazonaws.global.cloudfront.origin-facing`。VPC オリジンからの接続もこの範囲から来る）。ALB は内部用なので、そもそもインターネットからは届かない |
| API（Fargate のタスク） | 8080番：**ALB のセキュリティグループからだけ**。SSH はない（ECS Exec を使う） |
| RDS | PostgreSQL（5432番）：API のタスクのセキュリティグループからだけ（パフォーマンステストの一度きりのタスクも、同じセキュリティグループで動かす） |

- タスクには公開 IP が付くが、セキュリティグループで ALB 以外からの接続を受け付けない
- S3・CloudFront・ECR・SSM・SES はセキュリティグループではなく、IAM ロールとバケットポリシーで守る

### IAM ロールとバケットポリシー

| 誰が | できること |
|---|---|
| API のタスクロール | 画像のバケットの `s3:PutObject`・`s3:DeleteObject`（保存と削除）・`s3:GetObject`（署名付き URL の発行。署名付き URL は、署名したロールの権限で読まれるため）。このアカウントの SES の ID への `ses:SendEmail`。ECS Exec 用の `ssmmessages:*Channel` |
| タスクの実行ロール（ECS がタスクを起動するときに使う） | ECR からイメージを取る・ログを送る（`AmazonECSTaskExecutionRolePolicy`）。SSM のこのアプリの2つのパラメータを読む（`ssm:GetParameters`） |
| CloudFront（OAC） | 画面のバケットの `s3:GetObject`（読み取り）と `s3:ListBucket`（一覧。ないファイルを 403 ではなく 404 にするため）。`AWS:SourceArn` で自分のディストリビューションに限る |
| 署名付き URL を持つブラウザ | その画像1枚の読み取り（期限まで。下の「署名付き URL の注意」） |
| それ以外（インターネット） | 何もできない（画像のバケットに署名なしでアクセスすると 403） |

- **`s3:ListBucket` を許可する理由と注意**：S3 は、一覧の権限がない相手には、ないファイルを「ない（404）」と教えずに 403 を返す。許可すると 404 になる。ただし、バケットのルート（`/`）への GET は「一覧を取る」操作になるので、**CloudFront の `/` が S3 のルートに届かないようにする**（`default_root_object = "index.html"` で、`/` を `index.html` の取得に置き換える）。検索条件（`?list-type=2` など）は、CloudFront が S3 に送らない
- **署名付き URL の注意**
  - API のタスクロールの認証情報は一時的なもの（数時間ごとに入れ替わる）なので、署名付き URL にもその認証情報のトークンが入る。URL の期限（2時間）より先に認証情報の期限が来ると、その URL はそこで読めなくなる。そのときは、画面を読み直せば新しい URL になる。AWS で測るとき（README の手順 6）に、画像が読めなくなることがないかを見る
  - 記録を消す・公開範囲を狭めると、新しい URL は発行しないが、すでに渡した URL は期限まで読める（最長2時間）。期限つきの URL を選んだときに受け入れた性質（[技術スタック 3.9](./tech-stack.md#39-画像の閲覧制御--s3-の署名付き-url)「期限が切れれば見られなくなる」）。記録を消したときは画像のファイルも消すので、その時点で読めなくなる
- Terraform・`deploy.sh` を実行する IAM ユーザーの権限は `infra/terraform-iam-policy-1.json`・`infra/terraform-iam-policy-2.json`（「構築の手順」）

### セキュリティのヘッダー

S3 は画面の応答にセキュリティのヘッダーを付けないので、CloudFront の**レスポンスヘッダーポリシー**で付ける（`infra/security_headers.tf`）。画面・`/assets/*`・`/api/*` のすべてに同じポリシーを付ける（Spring も一部を付けるが、HTTP で受けているので HSTS は付かない）。

| ヘッダー | 値 | 防ぐもの |
|---|---|---|
| `Strict-Transport-Security` | `max-age=31536000`（1年） | HTTP への格下げ（一度来たブラウザは、次から必ず HTTPS でつなぐ）。`cloudfront.net` のほかのサブドメインは他人のものなので、`includeSubDomains`・`preload` は付けない |
| `Content-Security-Policy` | 下の表 | XSS で入れられたスクリプトや、ほかの場所からの読み込み |
| `X-Frame-Options` | `DENY` | ほかのサイトの枠（iframe）に埋め込む攻撃（クリックジャッキング） |
| `X-Content-Type-Options` | `nosniff` | `Content-Type` と違う種類として解釈させる攻撃 |
| `Referrer-Policy` | `strict-origin-when-cross-origin` | ほかのサイトへ移るときに、URL のパス（記録の ID など）を送らない。画像を S3 から読むときも、S3 にはドメインだけが送られる |
| `Permissions-Policy` | カメラ・マイク・位置情報・決済・USB を使わせない | 使わない機能の悪用 |

CSP：

| 指定 | 値 | 理由 |
|---|---|---|
| `default-src`・`script-src`・`style-src`・`connect-src`・`font-src` | `'self'` | JS・CSS・API はすべて同じドメイン。外部のサイトから読み込むものはない（フォント・解析ツールもない）。`'unsafe-inline'` は入れない（`index.html` にインラインのスクリプト・スタイルはなく、React・Recharts の `style` 属性は DOM の API で入るので許可はいらない） |
| `img-src` | `'self' blob: https://fitlog-images-<アカウントID>.s3.ap-northeast-1.amazonaws.com` | 記録の画像とアイコン（署名付き URL）。`blob:` は画像を選んだときのプレビュー（`URL.createObjectURL`） |
| `object-src` | `'none'` | プラグイン（`<object>`・`<embed>`）を使わない |
| `base-uri`・`form-action` | `'self'` | `<base>` やフォームの送信先を書き換える攻撃 |
| `frame-ancestors` | `'none'` | `X-Frame-Options: DENY` と同じ（CSP の新しい書き方） |

- 画像は `<img>` で表示するだけで、`fetch` では読まない。そのため、画像のバケットに CORS の設定はいらず、`connect-src` にも入れない
- 画像を S3 から直接返すので、画像の応答には CloudFront のヘッダーは付かない。アップロードできるのは JPEG・PNG・WebP だけで（中身を見て判定する）、保存のときに `Content-Type` を付けるので、HTML や SVG として解釈されることはない
- 外部のサイトから読み込むものを足すときは、CSP にそのドメインを足す。足さないと、ブラウザが読み込みを止める（コンソールに「Refused to ...」と出る）
- CSP は CloudFront が付けるので、手元の開発サーバーや E2E テストでは効かない。デプロイのあと、ブラウザで画面を操作し（画像の表示・アップロードのプレビューを含む）、コンソールに CSP の違反が出ないことを確かめる（README の手順 7 のブラウザのパフォーマンステストと一緒に行う）

## 本番用の設定

Spring Boot の `application.yml`・`application-production.yml` が、次の値を環境変数から受け取る。値はタスク定義に Terraform が入れる（秘密の値は SSM パラメータストアから ECS が入れる）。プロファイル（`production`）は `backend/Dockerfile` で指定している。

| 役割 | 環境変数 | 内容 |
|---|---|---|
| DB の接続先 | `DB_HOST`・`POSTGRES_PORT`・`POSTGRES_DB`・`POSTGRES_USER` | RDS のエンドポイントとユーザー名（手元の `.env` と同じ名前）。`perf_test = true` のときは `POSTGRES_DB` が `fitlog_perf` になる |
| DB のパスワード | `POSTGRES_PASSWORD`（SSM：`/fitlog/db-password`） | `terraform.tfvars` の `db_password` |
| JWT の署名鍵 | `JWT_SECRET`（SSM：`/fitlog/jwt-secret`） | 初めてデプロイするときに `deploy.sh` が作る（`openssl rand`）。2回目以降は同じ値を使う（変えると全員ログアウトになる）。リポジトリにも手元にも Terraform の state にも置かない。`terraform destroy` では消えない（無料なので残してよい。消すときは `aws ssm delete-parameter`） |
| リフレッシュトークンの Cookie | `REFRESH_TOKEN_COOKIE_SECURE=true` | Cookie に Secure 属性を付け、HTTPS のときだけ送らせる |
| 画像の保存先 | `S3_BUCKET`・`S3_REGION`・`S3_ENDPOINT`（空にする） | `S3_ENDPOINT` は手元の LocalStack 用なので、本番では空にする（空なら AWS の S3 に接続する。`application-production.yml` でも既定を空にしている）。アクセスキーはタスクロールから自動で取得されるため設定しない |
| メール | `MAIL_TRANSPORT=ses`・`MAIL_FROM`・`AWS_REGION` | SES で送る（`application-production.yml` でも既定を `ses` にしている。手元の Mailpit には送らない）。送信元は `terraform.tfvars` の `mail_from`（SES で確認済みのアドレス） |
| メールのリンク | `APP_BASE_URL` | CloudFront の URL（`https://xxxx.cloudfront.net`）。確認メール・パスワードの再設定のリンクの先頭になる。`application-production.yml` では既定を空にしているので、設定し忘れると壊れたリンクになり、すぐ気づける（手元の `http://localhost:5173` が本番のメールに入らない） |
| API 仕様書（Swagger UI） | `SPRINGDOC_ENABLED`（設定不要） | 本番では仕様書と Swagger UI を閉じ、API の一覧を外に見せない（`application-production.yml` で既定を閉じているので、設定し忘れても公開されない） |
| ログのバージョン | `APP_VERSION` | ログに入れるリリースの版。`deploy.sh` が git のコミットの短いハッシュをイメージに入れる（`docker build --build-arg`。コミットしていない変更があれば `-dirty` を付ける）。本番のログは JSON（ECS）で出す（[ログ・監視の運用方針](./observability.md)） |
| metrics | `MANAGEMENT_ENDPOINTS_WEB_EXPOSURE_INCLUDE=health,metrics`（`perf_test = true` のときだけ） | パフォーマンステストで、k6 の監視役が API の中の様子（スレッド・DB の接続など）を記録するため |
| メモリ | （Dockerfile の `-XX:MaxRAMPercentage=75`） | Java が使うメモリは、タスクのメモリ（1GB）の 75% まで |

- フロントエンドは API を同じドメインの `/api` で呼ぶので、API の URL をビルド時に埋め込む必要がない
- API のログは CloudWatch Logs に出る（`aws logs tail /ecs/fitlog-backend --follow`）
- 本番のイメージは、手元でも動かして確かめられる。手元の DB・LocalStack・Mailpit につなぐときは、`S3_ENDPOINT=http://host.docker.internal:4566`・`MAIL_TRANSPORT=smtp`・`MAIL_HOST=host.docker.internal` のように手元の部品を指定する（この PR で、新規登録のメール・ログイン・アイコンの保存と署名付き URL まで動くことを確かめた）

## 開発環境との対応

手元の開発環境は Docker Compose で AWS の各サービスを置き換える。

| 本番（AWS） | 開発環境（手元） |
|---|---|
| CloudFront（HTTPS） | なし（HTTP の `localhost:5173`。Cookie の Secure 属性は付けない） |
| CloudFront のパスの振り分け | Vite の開発サーバーのプロキシ（`/api` を `localhost:8080` に中継） |
| S3（画面）＋ CloudFront Functions | Vite の開発サーバー（`localhost:5173`。画面の URL は Vite が `index.html` を返す） |
| ECS Fargate（API のコンテナ） | Spring Boot（`localhost:8080`。`./gradlew bootRun`） |
| RDS for PostgreSQL 17 ＋ pg_bigm | pg_bigm 入りの PostgreSQL 17 のコンテナ（`db/Dockerfile`。テストも同じイメージ） |
| S3（画像） | LocalStack のコンテナ（`localstack/localstack:4.14.0`、`localhost:4566`）。署名付き URL も LocalStack の URL になる |
| SES | Mailpit のコンテナ（SMTP `1025`・画面 `8025`） |
| SSM パラメータストア | `.env`（Git に入れない） |

## 費用

**Fargate・ALB・RDS は、動かしている（存在している）時間だけ課金される**。学習用なので、確かめる期間だけ作り、終わったら `terraform destroy` で消す。料金は変わることがあるので、構築の前に AWS の料金ページで確認する。

| 項目 | 無料利用枠 | 今回の使い方と目安（東京リージョン、2026年12月時点の概算） |
|---|---|---|
| **ECS Fargate** | なし | 0.5 vCPU・1GB・ARM64 のタスク1つで、1日中動かすと1日 0.6 ドル程度。使わないときは `infra/servers.sh stop` でタスクを 0 にする |
| **ALB** | アカウント作成から12か月は月750時間 | **止める機能がない**。存在しているだけで1日 0.6 ドル程度 |
| RDS（db.t4g.micro・20GB） | アカウント作成から12か月は月750時間・20GB | 無料利用枠が終わっていれば、1日 0.6 ドル程度。自動バックアップ（7日）の保存は、DB の割り当て（20GB）までは無料 |
| 公開 IPv4 | （12か月の枠がある場合あり） | Fargate のタスクに1つ（動いている間だけ）。1日 0.12 ドル程度。ALB は内部用なので付かない |
| CloudFront・CloudFront Functions・VPC オリジン | 月1TB の転送・1,000万リクエスト・200万回の関数の実行（常時無料）。VPC オリジンは追加の料金なし | 収まる |
| S3 | 5GB（12か月） | 画面のファイルと学習用の画像なら収まる |
| SES | 確認済みのアドレスに送るだけなら、ほぼかからない（1,000通で 0.1 ドル） | 確かめるときの数通だけ |
| ECR | 月500MB（12か月） | イメージ1つは約 200MB。5つまで残すので、少し超えることがある（1GB で月に十数円程度） |
| CloudWatch Logs | 月5GB の取り込み・保存 | 14日で消すので収まる。パフォーマンステストの間は、RDS のログ（実行計画）が増える |
| SSM パラメータストア | 標準のパラメータは無料 | 2つ使う |
| AWS Budgets | 通知だけの予算（自動の操作を付けないもの）は無料 | 1つ使う |
| CloudWatch のアラーム・メトリクス | アラームのメトリクス10個、カスタムメトリクス10個 | アラームは13個（5xx の割合は3つのメトリクスを使う）なので、少し超える（月に1ドル前後）。ログから作るメトリクスは7個で収まる |
| SNS（アラームの通知） | メール1,000件 | 収まる |

- 全部を動かしたままにすると、**1日 2 ドル前後**（無料利用枠が終わっている場合）。予算（月 30 ドル）に収まるよう、使う日だけ作り、終わったら消す。API だけを止めても、ALB・RDS の分はかかり続ける
- 請求アラート（AWS Budgets）と監視のアラームは Terraform で一緒に作る。通知先のメールアドレスは `terraform.tfvars` の `budget_alert_email`。請求アラートは確認のメールなしで届く。監視のアラームは、初回に AWS から確認のメール（AWS Notification - Subscription Confirmation）が届くので、リンクを押して承認する（押すまで通知は届かない）

## 構築の手順

### 1. Terraform・デプロイを実行する IAM ユーザーに権限を付ける

Terraform と `deploy.sh` を実行する IAM ユーザーに、`infra/terraform-iam-policy-1.json`・`infra/terraform-iam-policy-2.json` の2つのポリシーを付ける（管理者のアカウントで行う）。管理ポリシーは1つ 6,144 文字（空白は数えない）までなので、2つに分けてある（1 はネットワーク・ロードバランサー・DB・S3・CloudFront・ECR、2 は ECS・ログ・SSM・IAM ロール・予算・SES・SNS・アラーム）。

1. IAM のコンソールの「ポリシー」→「ポリシーを作成」→「JSON」に `terraform-iam-policy-1.json` の中身を貼り、名前を `fitlog-terraform-1` にして作る
2. 同じように `terraform-iam-policy-2.json` から `fitlog-terraform-2` を作る
3. 「ユーザー」→ 実行するユーザー →「許可を追加」→「ポリシーを直接アタッチする」で、2つを付ける（ユーザー1人に付けられる管理ポリシーは 10 個まで）

作るリソースの名前（`fitlog-*`）に絞れるもの（RDS・S3・ECR・ECS・ログ・SSM・IAM ロール・予算）は絞ってある。前回の SNS アプリのポリシーは `sns-app-*` に絞ってあるので、そのままでは使えない。

### 2. 値を用意する

```bash
cp infra/terraform.tfvars.example infra/terraform.tfvars      # 値を入れる（Git には入れない）
```

- `db_password`（`openssl rand -hex 16` など）・`budget_alert_email`・`mail_from`・`ses_verified_emails` を入れる。`mail_from` は `ses_verified_emails` にも入れる（入れないと plan のときにエラーになる）
- Docker（イメージを作る）・Java 25・Node.js・AWS CLI（認証済み）・`dig` が手元に必要
- イメージの CPU の種類は、手元の PC と合わせる（Apple シリコンの Mac なら既定の `ARM64` のまま。Intel の PC なら `backend_cpu_architecture = "X86_64"`）

### 3. 作る

```bash
terraform -chdir=infra init
terraform -chdir=infra plan     # 作られるものを確かめる（67個）
terraform -chdir=infra apply    # 15〜20分ほどかかる（RDS と CloudFront・VPC オリジンに時間がかかる）
infra/deploy.sh                 # ビルドして配置し、動作を確かめる
```

- apply のあと、`ses_verified_emails` のそれぞれのアドレスに、AWS から確認のメール（Amazon Web Services – Email Address Verification Request）が届く。リンクを押すまで、そのアドレスからは送れず、そのアドレスへも送れない。`deploy.sh` が確認の済んでいないアドレスを知らせる
- `deploy.sh` の最後に、次のことを確かめる
  - 画面・画面の URL を直接開く・メールのリンクの画面・API が返る
  - ログインが必要な API・ない API は 401 になる（画面にならない）。ないファイルは 404
  - 画像のバケットは、署名のない URL では読めない・一覧も見られない（403）
  - ALB へ直接アクセスしてもつながらない・ALB の DNS 名はプライベート IP だけを返す
  - セキュリティのヘッダー（CSP・HSTS）と `Cache-Control`
- デプロイのあと、ブラウザで新規登録（確認済みのアドレスで）→ 確認メールのリンク → 記録の作成（画像つき）→ 画像の表示を一通り行い、コンソールに CSP の違反やエラーがないことを確かめる

### 4. 消す

```bash
infra/servers.sh stop             # API だけを止める（ALB・RDS の課金は続く）
terraform -chdir=infra destroy    # 全部消す（RDS のデータと S3 の画像も消える）
```

- destroy すると、RDS の自動バックアップも一緒に消える。データを残したいときは、destroy の前に RDS のスナップショットを手で取る（`aws rds create-db-snapshot --db-instance-identifier fitlog-db --db-snapshot-identifier fitlog-<日付>`。スナップショットは保存の料金がかかる）
- マイグレーションを確かめる一時的な DB（`fitlog-rehearsal`）は Terraform の外で作るので、destroy では消えない。残っていれば、destroy の前に `infra/migration-rehearsal.sh cleanup` で消す
- JWT の署名鍵（SSM）・SES の ID は、destroy のあとも残るもの（署名鍵）と消えるもの（SES の ID は消える。作り直すと確認のメールがもう一度届く）がある

## デプロイ・運用の考え方

**ビルドはすべて手元で行い、成果物だけを AWS に送る**（`infra/deploy.sh`）。

- API：`./gradlew bootJar` で jar を作り、`docker build` でイメージにして ECR に送る（タグは git の短いハッシュと `latest`）。脆弱性スキャンを確かめてから、ECS のサービスを入れ替え（`update-service --force-new-deployment`）、新しいタスクが ALB のヘルスチェックに通るまで待つ。始めた入れ替えの結果を ID で確かめ、失敗して前の版に戻ったときは、最近のログを出して止まる
- 画面：`npm run build` で作った `dist/` を S3 に送る。JS・CSS を先に送り、最後に `index.html` を送る（途中で、古い `index.html` が新しいファイルを探さないように）。前の版の JS・CSS は消さない（入れ替えの途中で、古い画面を開いている人が読み込めなくならないように）
- DB のテーブルは、Spring Boot の起動時に Flyway が作成・更新する。すでにある行に影響するマイグレーションを含む版は、[DB 設計「本番に載せたあとのマイグレーションの確かめ方」](./database.md#本番に載せたあとのマイグレーションの確かめ方)の手順で確かめ、当てる前にスナップショットを取る（`infra/migration-rehearsal.sh`。本番のスナップショットから作った一時的な DB に当ててみる・当てる直前のスナップショットを取る）
- API の起動・停止は `infra/servers.sh start|stop|status`（ECS のタスクの数を 1／0 にする）。画面（S3・CloudFront）は止めなくてよい。`stop` は「API の正常なタスクがない」アラームの通知を止めてから止め、`start`・`deploy.sh` が通知を戻す（わざと止めたときに鳴らないように）
- タスクを止めている間にアプリを開くと、画面は出るが、API は ALB が 503 を返す（ログインなどができない）
- ALB は止められないため、使わない期間は `terraform destroy` で環境ごと削除する

## 今後の課題（未対応）

| 項目 | 内容 |
|---|---|
| 監視を広げる | ダッシュボード・外形監視・ALB のアクセスログ（[ログ・監視の運用方針 7.4](./observability.md#74-作らなかったもの)） |
| 独自ドメイン | 取得したら、Route 53 と ACM（us-east-1 の証明書）を使って CloudFront に別名を付ける。SES も独自ドメインを確認して SPF・DKIM を設定すると、メールが迷惑メールに入りにくくなる |
| SES のサンドボックスの解除 | ほかの人に使ってもらう段階になったら、本番の利用を申請する |
| 冗長化 | 今はタスク1つ・RDS はシングル AZ。必要になったらタスクを2つにしてほかのアベイラビリティゾーンにも置き、RDS をマルチ AZ にする。ただし、毎日の掃除はタスクごとに動くので、そのときは1つのタスクだけで動かす仕組み（DB のロックなど）を足す |
| 画像の配信 | 画像の転送量が増えて、途中のキャッシュが必要になったら、CloudFront の署名付き URL・Cookie に移す（[技術スタック 3.9](./tech-stack.md#39-画像の閲覧制御--s3-の署名付き-url)） |
| Terraform の state | 手元の保存からリモート（S3）の保存への移行 |
| デプロイの自動化 | `deploy.sh` を GitHub Actions に移す（OIDC で AWS に入り、main にマージしたらデプロイする） |
| WAF | 公開して不正なアクセスが増えたら、CloudFront に AWS WAF を付ける（有料） |
