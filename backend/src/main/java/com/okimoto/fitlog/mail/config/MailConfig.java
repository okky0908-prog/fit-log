package com.okimoto.fitlog.mail.config;

import com.okimoto.fitlog.mail.service.MailGateway;
import com.okimoto.fitlog.mail.service.SesMailGateway;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.sesv2.SesV2Client;

/**
 * メールの送信の設定値を読み、送り方を選ぶ（app.mail.transport。docs/tech-stack.md 3.8）。
 *
 * <ul>
 *   <li>smtp（指定がないときも）：SMTP で送る（{@link com.okimoto.fitlog.mail.service.SmtpMailGateway}。手元の開発とテストは
 *       Mailpit）
 *   <li>ses：Amazon SES で送る（本番）。認証情報は ECS のタスクロールから取る
 * </ul>
 *
 * それ以外の値（書き間違い）では送り方を作らないので、メールを送る部品が作れず起動に失敗する
 */
@Configuration
@EnableConfigurationProperties(MailSendProperties.class)
public class MailConfig {

  @Bean
  @ConditionalOnProperty(prefix = "app.mail", name = "transport", havingValue = "ses")
  SesV2Client sesV2Client(@Value("${app.mail.ses-region:ap-northeast-1}") String region) {
    return SesV2Client.builder()
        .region(Region.of(region))
        .credentialsProvider(DefaultCredentialsProvider.builder().build())
        .build();
  }

  @Bean
  @ConditionalOnProperty(prefix = "app.mail", name = "transport", havingValue = "ses")
  MailGateway sesMailGateway(SesV2Client ses, MailSendProperties properties) {
    return new SesMailGateway(ses, properties);
  }
}
