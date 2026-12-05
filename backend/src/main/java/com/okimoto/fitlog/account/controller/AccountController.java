package com.okimoto.fitlog.account.controller;

import com.okimoto.fitlog.account.service.AccountDeletionService;
import com.okimoto.fitlog.account.service.AccountService;
import com.okimoto.fitlog.account.service.EmailChangeService;
import com.okimoto.fitlog.account.service.PasswordChangeService;
import com.okimoto.fitlog.auth.config.AuthenticatedUser;
import com.okimoto.fitlog.auth.controller.AuthResponse;
import com.okimoto.fitlog.auth.controller.MeResponse;
import com.okimoto.fitlog.auth.controller.RefreshTokenCookies;
import com.okimoto.fitlog.auth.service.AuthResult;
import com.okimoto.fitlog.common.controller.MaxBytes;
import com.okimoto.fitlog.image.service.ImageUrls;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** アカウントの API（docs/api.md A-10〜A-13） */
@RestController
@RequestMapping("/api/account")
public class AccountController {

  private final AccountService accountService;
  private final EmailChangeService emailChangeService;
  private final PasswordChangeService passwordChangeService;
  private final AccountDeletionService accountDeletionService;
  private final RefreshTokenCookies refreshTokenCookies;
  private final ImageUrls imageUrls;

  public AccountController(
      AccountService accountService,
      EmailChangeService emailChangeService,
      PasswordChangeService passwordChangeService,
      AccountDeletionService accountDeletionService,
      RefreshTokenCookies refreshTokenCookies,
      ImageUrls imageUrls) {
    this.accountService = accountService;
    this.emailChangeService = emailChangeService;
    this.passwordChangeService = passwordChangeService;
    this.accountDeletionService = accountDeletionService;
    this.refreshTokenCookies = refreshTokenCookies;
    this.imageUrls = imageUrls;
  }

  /**
   * A-11 のリクエスト。新しいパスワードの決まりは新規登録（A-01）と同じ。
   *
   * @param currentPassword 今のパスワード
   * @param newPassword 新しいパスワード（8〜72文字・72バイトまで）
   */
  public record PasswordChangeRequest(
      @NotEmpty(message = "今のパスワードを入力してください") String currentPassword,
      // @Size を2つ重ねると、仕様書には片方しか載らないので補う
      @Schema(minLength = 8, maxLength = 72)
          @NotNull(message = PASSWORD_MIN_MESSAGE)
          @Size(min = 8, message = PASSWORD_MIN_MESSAGE)
          @Size(max = 72, message = "パスワードは72文字以内で入力してください")
          @MaxBytes(value = 72, message = "パスワードが長すぎます（全角文字は1文字を3バイトとして、72バイトまで）")
          String newPassword) {}

  private static final String PASSWORD_MIN_MESSAGE = "パスワードは8文字以上で入力してください";

  /** A-11 パスワードの変更。すべての端末のリフレッシュトークンを無効にし、この端末用の新しいトークンを A-02 と同じ形で返す（この端末だけログインしたまま） */
  @PutMapping("/password")
  public ResponseEntity<AuthResponse> changePassword(
      @AuthenticationPrincipal AuthenticatedUser user,
      @Valid @RequestBody PasswordChangeRequest request) {
    AuthResult result =
        passwordChangeService.change(user.id(), request.currentPassword(), request.newPassword());
    return ResponseEntity.ok()
        .header(HttpHeaders.SET_COOKIE, refreshTokenCookies.issue(result.refreshToken()).toString())
        .body(AuthResponse.from(result, imageUrls));
  }

  /**
   * A-12 のリクエスト（DELETE に本文を付ける）。
   *
   * @param password 今のパスワード
   */
  public record AccountDeletionRequest(@NotEmpty(message = "パスワードを入力してください") String password) {}

  /** A-12 退会。204 と、リフレッシュトークンの Cookie を消す Set-Cookie を返す */
  // ResponseEntity でステータスを決めているので、API 仕様書には実際のステータスを明示する
  @ApiResponse(responseCode = "204", description = "No Content")
  @DeleteMapping
  public ResponseEntity<Void> deleteAccount(
      @AuthenticationPrincipal AuthenticatedUser user,
      @Valid @RequestBody AccountDeletionRequest request) {
    accountDeletionService.delete(user.id(), request.password());
    return ResponseEntity.noContent()
        .header(HttpHeaders.SET_COOKIE, refreshTokenCookies.clear().toString())
        .build();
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
