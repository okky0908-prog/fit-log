# --- メールの送信（Amazon SES。サンドボックス）---
# 確認メール・パスワードの再設定のメールを、API のタスクロールの権限で送る（SesMailGateway。docs/tech-stack.md 3.8）。
# SES は最初「サンドボックス」で、確認済みのアドレスにしか送れない（1日200通・1秒に1通まで）。
# このアプリはサンドボックスのまま使う（docs/non-functional-requirements.md「メール」）。
# 送信元と、確かめに使う宛先のアドレスをここで ID として登録する。apply すると、それぞれのアドレスに
# AWS から確認のメール（Amazon Web Services – Email Address Verification Request）が届き、リンクを押すと使えるようになる

resource "aws_sesv2_email_identity" "verified" {
  for_each = toset(var.ses_verified_emails)

  email_identity = each.value
}
