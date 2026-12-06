package com.okimoto.fitlog.mail.service;

import com.okimoto.fitlog.mail.config.MailSendProperties;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Service;

/**
 * SMTP でメールを送る（手元の開発とテストは Mailpit。application.yml の spring.mail）。app.mail.transport が smtp
 * のとき・指定がないときに使う（本番の SES は {@link com.okimoto.fitlog.mail.config.MailConfig}）
 */
@Service
@ConditionalOnProperty(
    prefix = "app.mail",
    name = "transport",
    havingValue = "smtp",
    matchIfMissing = true)
public class SmtpMailGateway implements MailGateway {

  private final JavaMailSender mailSender;
  private final MailSendProperties properties;

  public SmtpMailGateway(JavaMailSender mailSender, MailSendProperties properties) {
    this.mailSender = mailSender;
    this.properties = properties;
  }

  @Override
  public void send(String to, String subject, String text) {
    SimpleMailMessage message = new SimpleMailMessage();
    message.setFrom(properties.from());
    message.setTo(to);
    message.setSubject(subject);
    message.setText(text);
    mailSender.send(message);
  }
}
