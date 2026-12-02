package com.okimoto.fitlog.auth.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;

/**
 * A-08 の申請を受けて、別のスレッドで再設定のメールを送る（docs/api.md A-08）。
 *
 * <p>登録されているかどうかを調べるところから別のスレッドで行う。申請の応答は、登録されている・いない・上限を超えた・メールを送れない、のどれでも同じ速さで同じ 202
 * になり、応答から登録の有無が分からない
 */
@Component
public class PasswordResetMailer {

  private static final Logger log = LoggerFactory.getLogger(PasswordResetMailer.class);

  private final PasswordResetService passwordResetService;

  public PasswordResetMailer(PasswordResetService passwordResetService) {
    this.passwordResetService = passwordResetService;
  }

  /**
   * @param email 入力されたアドレス。前後の空白を除き、小文字にそろえてから探す
   */
  @Async
  public void sendLink(String email) {
    try {
      passwordResetService.sendLink(AuthService.normalizeEmail(email));
    } catch (RuntimeException e) {
      log.warn("再設定のメールの処理に失敗しました", e);
    }
  }
}
