package com.okimoto.fitlog.auth.controller;

import com.okimoto.fitlog.auth.config.RefreshTokenProperties;
import java.time.Duration;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

/**
 * リフレッシュトークンの Cookie を作る（新規登録・ログイン・再発行・ログアウト・パスワードの変更・退会）。
 *
 * <ul>
 *   <li>HttpOnly：JavaScript から読めない（XSS で盗まれにくい）
 *   <li>SameSite=Strict：ほかのサイトからのリクエストには付かない（CSRF の対策）
 *   <li>Secure：HTTPS のときだけ送る（本番。手元の開発は HTTP なので、設定で切り替える）
 *   <li>Path=/api/auth：再発行・ログアウトにだけ送る。ほかのパスの応答（A-11・A-12）からも、この Path の Cookie を作り直せる・消せる
 * </ul>
 */
@Component
public class RefreshTokenCookies {

  static final String NAME = "refresh_token";
  private static final String PATH = "/api/auth";

  private final RefreshTokenProperties properties;

  public RefreshTokenCookies(RefreshTokenProperties properties) {
    this.properties = properties;
  }

  /** 新しいリフレッシュトークンを入れた Cookie（有効期限はトークンと同じ） */
  public ResponseCookie issue(String refreshToken) {
    return build(refreshToken, properties.expiration());
  }

  /** Cookie を消す（ログアウト・退会） */
  public ResponseCookie clear() {
    return build("", Duration.ZERO);
  }

  private ResponseCookie build(String value, Duration maxAge) {
    return ResponseCookie.from(NAME, value)
        .httpOnly(true)
        .secure(properties.cookieSecure())
        .sameSite("Strict")
        .path(PATH)
        .maxAge(maxAge)
        .build();
  }
}
