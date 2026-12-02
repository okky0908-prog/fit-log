package com.okimoto.fitlog.account.controller;

import com.okimoto.fitlog.account.service.AccountService;
import com.okimoto.fitlog.account.service.EmailChangeService;
import com.okimoto.fitlog.auth.config.AuthenticatedUser;
import com.okimoto.fitlog.auth.controller.MeResponse;
import com.okimoto.fitlog.image.service.ImageUrls;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** アカウントの API（docs/api.md A-10・A-13）。パスワードの変更・退会（A-11・A-12）は段階 5 の 3-2 で足す */
@RestController
@RequestMapping("/api/account")
public class AccountController {

  private final AccountService accountService;
  private final EmailChangeService emailChangeService;
  private final ImageUrls imageUrls;

  public AccountController(
      AccountService accountService, EmailChangeService emailChangeService, ImageUrls imageUrls) {
    this.accountService = accountService;
    this.emailChangeService = emailChangeService;
    this.imageUrls = imageUrls;
  }

  /**
   * A-10 のリクエスト。新しいアドレスの形は、前後の空白を除いてから Service で確かめる。
   *
   * @param newEmail 新しいメールアドレス
   * @param password 今のパスワード
   */
  public record EmailChangeRequest(
      String newEmail, @NotEmpty(message = "パスワードを入力してください") String password) {}

  /** A-10 メールアドレスの変更の申請。新しいアドレスに確認用のリンクを送る（開くまで今のアドレスのまま） */
  @PostMapping("/email")
  @ResponseStatus(HttpStatus.ACCEPTED)
  public void requestEmailChange(
      @AuthenticationPrincipal AuthenticatedUser user,
      @Valid @RequestBody EmailChangeRequest request) {
    emailChangeService.request(user.id(), request.newEmail(), request.password());
  }

  /**
   * A-13 のリクエスト。送った項目だけを変える（null の項目は変えない）。
   *
   * @param weightUnit 重さの単位（kg・lb）
   * @param distanceUnit 距離の単位（km・mi）
   * @param isPrivate 鍵アカウントにするか
   */
  public record SettingsRequest(String weightUnit, String distanceUnit, Boolean isPrivate) {}

  /** A-13 設定の変更。変えたあとの Me を返す */
  @PatchMapping("/settings")
  public MeResponse updateSettings(
      @AuthenticationPrincipal AuthenticatedUser user, @RequestBody SettingsRequest request) {
    return MeResponse.from(
        accountService.updateSettings(
            user.id(),
            new AccountService.Settings(
                request.weightUnit(), request.distanceUnit(), request.isPrivate())),
        imageUrls);
  }
}
