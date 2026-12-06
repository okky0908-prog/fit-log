# --- セキュリティのヘッダー（CloudFront のレスポンスヘッダーポリシー）---
# 画面（S3 の index.html・JS・CSS）には、S3 がヘッダーを付けないので、CloudFront で付ける。
# API にも同じポリシーを付ける（Spring も X-Frame-Options などを付けるが、HSTS は HTTP で受けているので付かない）。
# 詳しくは docs/infrastructure.md「セキュリティのヘッダー」

locals {
  # 画面の CSP。読み込んでよい場所を、自分のドメイン（'self'）と画像のバケットだけに絞る。
  # - script-src・style-src に 'unsafe-inline' を入れない（index.html にインラインのスクリプト・スタイルはない。React・Recharts の style 属性は DOM の API で入るので許可はいらない）
  # - img-src の画像のバケットは、API が発行した署名付き URL（https://<バケット>.s3.<リージョン>.amazonaws.com/...。ImageUrls）
  # - img-src の blob: は、記録の画像・アイコンを選んだときのプレビュー（URL.createObjectURL）のため
  # - frame-ancestors 'none'：ほかのサイトの枠（iframe）に埋め込ませない（クリックジャッキング対策。X-Frame-Options: DENY と同じ）
  app_content_security_policy = join("; ", [
    "default-src 'self'",
    "script-src 'self'",
    "style-src 'self'",
    "img-src 'self' blob: https://${aws_s3_bucket.images.bucket_regional_domain_name}",
    "connect-src 'self'",
    "font-src 'self'",
    "object-src 'none'",
    "base-uri 'self'",
    "form-action 'self'",
    "frame-ancestors 'none'",
  ])
}

resource "aws_cloudfront_response_headers_policy" "app" {
  name    = "${var.project_name}-app-security-headers"
  comment = "Security headers for the app (frontend and API)"

  security_headers_config {
    # HTTPS だけで接続させる（1年）。cloudfront.net のサブドメインはほかの人のものなので、includeSubDomains・preload は付けない
    strict_transport_security {
      access_control_max_age_sec = 31536000
      include_subdomains         = false
      preload                    = false
      override                   = true
    }

    content_security_policy {
      content_security_policy = local.app_content_security_policy
      override                = true
    }

    frame_options {
      frame_option = "DENY"
      override     = true
    }

    content_type_options {
      override = true
    }

    # ほかのサイトへ移るときは、URL のパス（記録の ID など）を送らず、ドメインだけを送る。
    # 画像の署名付き URL を読むときも、S3 にはドメインだけが送られる
    referrer_policy {
      referrer_policy = "strict-origin-when-cross-origin"
      override        = true
    }
  }

  # 使わないブラウザの機能（カメラ・マイク・位置情報など）を、このサイトでは使えないようにする
  custom_headers_config {
    items {
      header   = "Permissions-Policy"
      value    = "camera=(), microphone=(), geolocation=(), payment=(), usb=()"
      override = true
    }
  }
}
