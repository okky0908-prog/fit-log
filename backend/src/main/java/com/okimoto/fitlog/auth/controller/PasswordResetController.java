package com.okimoto.fitlog.auth.controller;

import com.okimoto.fitlog.auth.service.PasswordResetMailer;
import com.okimoto.fitlog.auth.service.PasswordResetService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** パスワードのリセット（A-08・A-09）。docs/api.md。ログインしていなくても呼べる */
@RestController
public class PasswordResetController {

  private final PasswordResetMailer passwordResetMailer;
  private final PasswordResetService passwordResetService;

  public PasswordResetController(
      PasswordResetMailer passwordResetMailer, PasswordResetService passwordResetService) {
    this.passwordResetMailer = passwordResetMailer;
    this.passwordResetService = passwordResetService;
  }

  /** A-08 パスワードのリセットの申請。登録されているかどうかに関係なく 202（メールは別のスレッドで送る） */
  @PostMapping("/api/auth/password-reset")
  @ResponseStatus(HttpStatus.ACCEPTED)
  public void request(@Valid @RequestBody PasswordResetRequest request) {
    passwordResetMailer.sendLink(request.email());
  }

  /** A-09 パスワードの再設定。トークンを URL のクエリではなく本文で受け取るのは、サーバーのアクセスログに残さないため */
  @PostMapping("/api/auth/password-reset/confirm")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void confirm(@Valid @RequestBody PasswordResetConfirmRequest request) {
    passwordResetService.reset(request.token(), request.newPassword());
  }
}
