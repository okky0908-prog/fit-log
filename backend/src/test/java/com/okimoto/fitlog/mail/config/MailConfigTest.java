package com.okimoto.fitlog.mail.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.okimoto.fitlog.mail.service.MailGateway;
import com.okimoto.fitlog.mail.service.SesMailGateway;
import com.okimoto.fitlog.mail.service.SmtpMailGateway;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.mail.javamail.JavaMailSender;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.sesv2.SesV2Client;

/**
 * メールの送り方の切り替え（app.mail.transport。docs/tech-stack.md 3.8）。手元の開発とテストは SMTP（Mailpit）、本番は SES。
 *
 * <p>同値分割：指定なし / smtp / ses / それ以外
 */
class MailConfigTest {

  private final ApplicationContextRunner runner =
      new ApplicationContextRunner()
          .withUserConfiguration(MailConfig.class, SmtpMailGateway.class)
          .withBean(JavaMailSender.class, () -> mock(JavaMailSender.class))
          .withPropertyValues("app.mail.from=noreply@fitlog.example");

  @Test
  void 指定がなければ_SMTPで送る() {
    runner.run(context -> {
      assertThat(context).getBean(MailGateway.class).isInstanceOf(SmtpMailGateway.class);
      assertThat(context).doesNotHaveBean(SesV2Client.class);
    });
  }

  @Test
  void smtpなら_SMTPで送る() {
    runner
        .withPropertyValues("app.mail.transport=smtp")
        .run(context ->
            assertThat(context).getBean(MailGateway.class).isInstanceOf(SmtpMailGateway.class));
  }

  @Test
  void sesなら_SESで送り_SESのクライアントは指定のリージョンにつなぐ() {
    runner
        .withPropertyValues("app.mail.transport=ses", "app.mail.ses-region=us-west-2")
        .run(context -> {
          assertThat(context).getBean(MailGateway.class).isInstanceOf(SesMailGateway.class);
          assertThat(context.getBean(SesV2Client.class).serviceClientConfiguration().region())
              .isEqualTo(Region.US_WEST_2);
        });
  }

  /** 書き間違い。送り方がないので、メールを送る部品（確認メールなど）が作れず、起動に失敗する */
  @Test
  void それ以外なら_送り方を作らない() {
    runner
        .withPropertyValues("app.mail.transport=sendgrid")
        .run(context -> assertThat(context).doesNotHaveBean(MailGateway.class));
  }
}
