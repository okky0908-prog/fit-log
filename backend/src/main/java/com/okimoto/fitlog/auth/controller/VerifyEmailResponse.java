package com.okimoto.fitlog.auth.controller;

import com.okimoto.fitlog.auth.service.EmailVerificationService;

/**
 * A-06 のレスポンス。
 *
 * @param result {@code verified}（メールアドレスの確認）か {@code email_changed}（メールアドレスの変更の確認）
 * @param email 確認したメールアドレス（変更のときは新しいアドレス）
 */
public record VerifyEmailResponse(String result, String email) {

  static VerifyEmailResponse from(EmailVerificationService.Verified verified) {
    return new VerifyEmailResponse(
        verified.changed() ? "email_changed" : "verified", verified.email());
  }
}
