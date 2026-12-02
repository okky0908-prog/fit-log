package com.okimoto.fitlog.auth.service;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import org.junit.jupiter.api.Test;

/** A-08 の申請を受けて再設定のメールを送る部品。別のスレッドで動くこと・Mailpit に届くことは、結合テスト（PasswordResetIntegrationTest）で確かめる */
class PasswordResetMailerTest {

  private final PasswordResetService passwordResetService = mock(PasswordResetService.class);
  private final PasswordResetMailer mailer = new PasswordResetMailer(passwordResetService);

  @Test
  void 前後の空白を除き_小文字にそろえたアドレスで送る() {
    mailer.sendLink("  Yamada@Example.COM ");

    verify(passwordResetService).sendLink("yamada@example.com");
  }

  /** 申請の応答はもう返しているので、失敗はログに残すだけ */
  @Test
  void 失敗しても例外を外に出さない() {
    willThrow(new IllegalStateException("DB につながらない"))
        .given(passwordResetService)
        .sendLink("yamada@example.com");

    assertThatCode(() -> mailer.sendLink("yamada@example.com")).doesNotThrowAnyException();
  }
}
