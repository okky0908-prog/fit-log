package com.okimoto.fitlog.mail.service;

/**
 * メールを送る窓口（docs/tech-stack.md 3.8）。手元の開発とテストは SMTP で Mailpit に送り（{@link SmtpMailGateway}）、本番は
 * Amazon SES で送る（{@link SesMailGateway}）。どちらを使うかは app.mail.transport で決める（{@link
 * com.okimoto.fitlog.mail.config.MailConfig}）
 */
public interface MailGateway {

  /**
   * テキストのメールを1通送る。
   *
   * @throws org.springframework.mail.MailException 送れなかったとき
   */
  void send(String to, String subject, String text);
}
