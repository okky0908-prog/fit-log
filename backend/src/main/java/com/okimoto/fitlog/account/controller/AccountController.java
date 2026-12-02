package com.okimoto.fitlog.account.controller;

import com.okimoto.fitlog.account.service.AccountService;
import com.okimoto.fitlog.auth.config.AuthenticatedUser;
import com.okimoto.fitlog.auth.controller.MeResponse;
import com.okimoto.fitlog.image.service.ImageUrls;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** アカウントの API（docs/api.md A-13）。メールアドレス・パスワードの変更・退会（A-08〜A-12）は段階 5 で足す */
@RestController
@RequestMapping("/api/account")
public class AccountController {

  private final AccountService accountService;
  private final ImageUrls imageUrls;

  public AccountController(AccountService accountService, ImageUrls imageUrls) {
    this.accountService = accountService;
    this.imageUrls = imageUrls;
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
