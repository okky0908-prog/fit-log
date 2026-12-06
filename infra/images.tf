# --- 画像の保存（S3。非公開）---
# 記録の画像とアイコンを置く。バケットは公開せず、CloudFront も通さない（前回の SNS アプリとの違い。docs/tech-stack.md 3.9）。
# 閲覧を許したときだけ、API が署名付き URL（期限つき）を発行し、ブラウザはその URL で S3 から直接読む（ImageUrls）。
# 書き込み・削除・署名付き URL の発行は、API のタスクロール（ecs.tf）だけができる

# バケット名は世界で1つにする必要があるので、アカウント ID を付ける
resource "aws_s3_bucket" "images" {
  bucket = "${var.project_name}-images-${data.aws_caller_identity.current.account_id}"
  # 学習用の環境のため、画像が残っていても terraform destroy で削除できるようにする
  force_destroy = true

  tags = {
    Name = "${var.project_name}-images"
  }
}

resource "aws_s3_bucket_public_access_block" "images" {
  bucket = aws_s3_bucket.images.id

  block_public_acls       = true
  block_public_policy     = true
  ignore_public_acls      = true
  restrict_public_buckets = true
}

# ACL を使わず、バケットの持ち主がすべてのファイルを持つ
resource "aws_s3_bucket_ownership_controls" "images" {
  bucket = aws_s3_bucket.images.id

  rule {
    object_ownership = "BucketOwnerEnforced"
  }
}

# 署名付き URL を含め、HTTPS でない接続を断る（署名付き URL は https:// で作っている）
data "aws_iam_policy_document" "images_bucket" {
  statement {
    sid     = "DenyInsecureTransport"
    effect  = "Deny"
    actions = ["s3:*"]
    resources = [
      aws_s3_bucket.images.arn,
      "${aws_s3_bucket.images.arn}/*",
    ]

    principals {
      type        = "*"
      identifiers = ["*"]
    }

    condition {
      test     = "Bool"
      variable = "aws:SecureTransport"
      values   = ["false"]
    }
  }
}

resource "aws_s3_bucket_policy" "images" {
  bucket = aws_s3_bucket.images.id
  policy = data.aws_iam_policy_document.images_bucket.json

  # パブリックアクセスのブロックを先に設定してから、ポリシーを付ける
  depends_on = [aws_s3_bucket_public_access_block.images]
}
