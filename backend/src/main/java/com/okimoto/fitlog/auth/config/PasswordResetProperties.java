package com.okimoto.fitlog.auth.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * パスワードのリセットの設定（application.yml の app.password-reset）。
 *
 * @param expiration 再設定用のリンクの有効期限（30分。発行からちょうど30分で使えなくなる）
 * @param linkUrl 再設定の画面（S-04）の URL。ここに {@code ?token=…} を付けてメールに書く
 */
@ConfigurationProperties(prefix = "app.password-reset")
public record PasswordResetProperties(Duration expiration, String linkUrl) {}
