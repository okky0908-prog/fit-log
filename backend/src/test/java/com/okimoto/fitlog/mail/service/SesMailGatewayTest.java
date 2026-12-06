package com.okimoto.fitlog.mail.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.okimoto.fitlog.mail.config.MailSendProperties;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mail.MailSendException;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.services.sesv2.SesV2Client;
import software.amazon.awssdk.services.sesv2.model.Content;
import software.amazon.awssdk.services.sesv2.model.MessageRejectedException;
import software.amazon.awssdk.services.sesv2.model.SendEmailRequest;

/**
 * Amazon SES でメールを送る（docs/tech-stack.md 3.8）。SES とは通信せず、SDK のクライアントに渡す内容と、失敗したときの扱いを確かめる。
 *
 * <p>失敗は Spring の MailException に変える。呼び出し側（確認メール・パスワードの再設定）は、SMTP のときと同じ扱い（503・ログだけ）にする
 */
class SesMailGatewayTest {

  private static final String FROM = "noreply@fitlog.example";

  private final SesV2Client ses = mock(SesV2Client.class);
  private final SesMailGateway gateway =
      new SesMailGateway(
          ses, new MailSendProperties(FROM, 5, Duration.ofHours(1), Duration.ofDays(1)));

  @Test
  void 送信元_宛先_件名_本文をSESに渡す_日本語はUTF8で送る() {
    gateway.send("yamada@example.com", "メールアドレスの確認", "次のリンクを開いてください");

    ArgumentCaptor<SendEmailRequest> captor = ArgumentCaptor.forClass(SendEmailRequest.class);
    verify(ses).sendEmail(captor.capture());
    SendEmailRequest request = captor.getValue();
    assertThat(request.fromEmailAddress()).isEqualTo(FROM);
    assertThat(request.destination().toAddresses()).containsExactly("yamada@example.com");
    Content subject = request.content().simple().subject();
    Content body = request.content().simple().body().text();
    assertThat(subject.data()).isEqualTo("メールアドレスの確認");
    assertThat(subject.charset()).isEqualTo(StandardCharsets.UTF_8.name());
    assertThat(body.data()).isEqualTo("次のリンクを開いてください");
    assertThat(body.charset()).isEqualTo(StandardCharsets.UTF_8.name());
    // テキストだけのメール（HTML の本文は付けない）
    assertThat(request.content().simple().body().html()).isNull();
  }

  /** SES が断ったとき（サンドボックスで、確認していない宛先に送ったなど） */
  @Test
  void SESが断ったら_MailSendExceptionにする() {
    MessageRejectedException rejected =
        MessageRejectedException.builder().message("Email address is not verified.").build();
    given(ses.sendEmail(any(SendEmailRequest.class))).willThrow(rejected);

    assertThatThrownBy(() -> gateway.send("yamada@example.com", "件名", "本文"))
        .isInstanceOf(MailSendException.class)
        .hasCause(rejected);
  }

  /** SES に届かなかったとき（通信の失敗・認証情報が取れないなど） */
  @Test
  void SESに届かなかったら_MailSendExceptionにする() {
    SdkClientException unreachable = SdkClientException.create("Unable to execute HTTP request");
    given(ses.sendEmail(any(SendEmailRequest.class))).willThrow(unreachable);

    assertThatThrownBy(() -> gateway.send("yamada@example.com", "件名", "本文"))
        .isInstanceOf(MailSendException.class)
        .hasCause(unreachable);
  }
}
