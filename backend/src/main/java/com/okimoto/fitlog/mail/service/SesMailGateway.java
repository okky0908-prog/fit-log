package com.okimoto.fitlog.mail.service;

import com.okimoto.fitlog.mail.config.MailSendProperties;
import java.nio.charset.StandardCharsets;
import org.springframework.mail.MailSendException;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.services.sesv2.SesV2Client;
import software.amazon.awssdk.services.sesv2.model.Content;
import software.amazon.awssdk.services.sesv2.model.SendEmailRequest;

/**
 * Amazon SES でメールを送る（本番。docs/tech-stack.md 3.8）。認証情報は ECS のタスクロールから取る（鍵をサーバーに置かない）。
 *
 * <p>Bean は {@link com.okimoto.fitlog.mail.config.MailConfig} が、app.mail.transport が ses
 * のときだけ作る。SES の失敗は Spring の {@link MailSendException} に変え、呼び出し側は SMTP のときと同じ扱いにする
 */
public class SesMailGateway implements MailGateway {

  private final SesV2Client ses;
  private final MailSendProperties properties;

  public SesMailGateway(SesV2Client ses, MailSendProperties properties) {
    this.ses = ses;
    this.properties = properties;
  }

  @Override
  public void send(String to, String subject, String text) {
    SendEmailRequest request =
        SendEmailRequest.builder()
            .fromEmailAddress(properties.from())
            .destination(d -> d.toAddresses(to))
            .content(c -> c.simple(m -> m.subject(utf8(subject)).body(b -> b.text(utf8(text)))))
            .build();
    try {
      ses.sendEmail(request);
    } catch (SdkException e) {
      throw new MailSendException("SES でメールを送れませんでした", e);
    }
  }

  private static Content utf8(String data) {
    return Content.builder().data(data).charset(StandardCharsets.UTF_8.name()).build();
  }
}
