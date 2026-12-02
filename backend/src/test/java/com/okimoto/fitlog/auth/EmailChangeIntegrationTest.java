package com.okimoto.fitlog.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.okimoto.fitlog.mail.repository.MailSendLogRepository;
import com.okimoto.fitlog.mail.repository.MailType;
import com.okimoto.fitlog.support.MailpitClient;
import com.okimoto.fitlog.support.MailpitClient.Mail;
import com.okimoto.fitlog.support.TestcontainersConfiguration;
import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.ObjectMapper;

/**
 * メールアドレスの変更（A-10）と、それにかかわる A-06 の {@code email_changed}・A-07 の変更の確認待ちを、API から DB・Mailpit
 * まで通して確かめる。状態遷移は docs/test-plan.md 5.7「確認用のトークン」、送信の上限は 4.8、同時の操作は 4.6。
 *
 * <p>DB と Mailpit はテスト全体で共有するので、テストごとに違うアドレスを使う
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class EmailChangeIntegrationTest {

  private static final AtomicInteger SEQUENCE = new AtomicInteger();
  private static final Pattern LINK =
      Pattern.compile("http://localhost:5173/verify-email\\?token=(\\S+)");
  private static final String CHANGE_SUBJECT = "【FIT LOG】メールアドレスの変更の確認";
  private static final String PASSWORD = "password123";

  @Autowired private MockMvc mockMvc;
  @Autowired private ObjectMapper objectMapper;
  @Autowired private MailSendLogRepository mailSendLogRepository;
  @Autowired private Clock clock;

  @Test
  void 申請すると新しいアドレスにリンクが届き_開くまでは今のアドレスのまま_開くと変わる() throws Exception {
    User user = signup();
    String newEmail = newAddress();

    change(user, newEmail, PASSWORD).andExpect(status().isAccepted());
    Mail mail = awaitMails(newEmail, 1).getFirst();
    assertThat(mail.subject()).isEqualTo(CHANGE_SUBJECT);
    me(user).andExpect(jsonPath("$.email").value(user.email()));
    login(user.email()).andExpect(status().isOk());

    verify(tokenIn(mail))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.result").value("email_changed"))
        .andExpect(jsonPath("$.email").value(newEmail));

    // 今のアドレスが未確認でも、新しいアドレスを確認したので確認済みになる
    me(user)
        .andExpect(jsonPath("$.email").value(newEmail))
        .andExpect(jsonPath("$.emailVerified").value(true));
    login(newEmail).andExpect(status().isOk());
    login(user.email()).andExpect(status().isUnauthorized());
    verify(tokenIn(mail)).andExpect(jsonPath("$.code").value("INVALID_TOKEN"));
  }

  @Test
  void 新しいアドレスは前後の空白を除き_小文字にそろえる() throws Exception {
    User user = signup();
    String newEmail = newAddress();

    change(user, "  " + newEmail.toUpperCase() + " ", PASSWORD).andExpect(status().isAccepted());

    verify(tokenIn(awaitMails(newEmail, 1).getFirst()))
        .andExpect(jsonPath("$.email").value(newEmail));
  }

  @Test
  void パスワードが違えば400のINCORRECT_PASSWORDで_401にしない_メールは送らない() throws Exception {
    User user = signup();
    String newEmail = newAddress();

    change(user, newEmail, "wrong-password")
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("INCORRECT_PASSWORD"));
    // 72バイトを超えるパスワードも、照合せずに違うとする
    change(user, newEmail, "あ".repeat(25))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("INCORRECT_PASSWORD"));

    assertThat(MailpitClient.messagesTo(newEmail)).isEmpty();
  }

  @Test
  void 今と同じアドレスなら400() throws Exception {
    User user = signup();

    change(user, " " + user.email().toUpperCase(), PASSWORD)
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        .andExpect(jsonPath("$.errors[0].field").value("newEmail"))
        .andExpect(jsonPath("$.errors[0].message").value("今のメールアドレスと同じです"));
  }

  @Test
  void ほかの人が使っているアドレスなら409() throws Exception {
    User user = signup();
    User other = signup();

    change(user, other.email(), PASSWORD)
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("ALREADY_REGISTERED"))
        .andExpect(jsonPath("$.errors[0].field").value("newEmail"))
        .andExpect(jsonPath("$.errors[0].message").value("このメールアドレスはすでに登録されています"));
  }

  @Test
  void 入力の形が違えば400() throws Exception {
    User user = signup();

    for (String email : new String[] {"", "yamada", "a".repeat(250) + "@x.jp"}) {
      change(user, email, PASSWORD)
          .andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
          .andExpect(jsonPath("$.errors[0].field").value("newEmail"));
    }
    change(user, newAddress(), "")
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors[0].field").value("password"))
        .andExpect(jsonPath("$.errors[0].message").value("パスワードを入力してください"));
  }

  @Test
  void 新しいアドレスに1時間で5通まで_6通目は429() throws Exception {
    User user = signup();
    String newEmail = newAddress();

    for (int i = 0; i < 5; i++) {
      change(user, newEmail, PASSWORD).andExpect(status().isAccepted());
    }
    change(user, newEmail, PASSWORD)
        .andExpect(status().isTooManyRequests())
        .andExpect(jsonPath("$.code").value("TOO_MANY_EMAILS"));

    awaitMails(newEmail, 5);
    assertThat(MailpitClient.messagesTo(newEmail)).hasSize(5);
  }

  @Test
  void もう一度申請すると_前のリンクは使えない() throws Exception {
    User user = signup();
    String first = newAddress();
    String second = newAddress();
    change(user, first, PASSWORD);
    Mail firstMail = awaitMails(first, 1).getFirst();

    change(user, second, PASSWORD);
    Mail secondMail = awaitMails(second, 1).getFirst();

    verify(tokenIn(firstMail)).andExpect(jsonPath("$.code").value("INVALID_TOKEN"));
    verify(tokenIn(secondMail)).andExpect(jsonPath("$.email").value(second));
  }

  /** docs/test-plan.md 5.7「変更の申請中に、新しいアドレスがほかの人に登録された」 */
  @Test
  void リンクを開く前に新しいアドレスがほかの人に登録されたら409で_今のアドレスのまま() throws Exception {
    User user = signup();
    String newEmail = newAddress();
    change(user, newEmail, PASSWORD);
    Mail mail = awaitMails(newEmail, 1).getFirst();
    signupWith(newEmail);

    verify(tokenIn(mail))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.code").value("ALREADY_REGISTERED"))
        .andExpect(jsonPath("$.errors[0].field").value("email"));

    me(user).andExpect(jsonPath("$.email").value(user.email()));
  }

  /** docs/test-plan.md 5.7。今のアドレスが確認済みでも 409 にせず、変更の確認用のリンクを新しいアドレスに送り直す */
  @Test
  void 確認済みで変更の確認待ちのときに再送すると_新しいアドレスに送り直し_前のリンクは使えない() throws Exception {
    User user = signup();
    verify(tokenIn(awaitMails(user.email(), 1).getFirst())).andExpect(status().isOk());
    String newEmail = newAddress();
    change(user, newEmail, PASSWORD);
    Mail first = awaitMails(newEmail, 1).getFirst();

    resend(user).andExpect(status().isAccepted());
    List<Mail> mails = awaitMails(newEmail, 2);

    assertThat(mails.getFirst().subject()).isEqualTo(CHANGE_SUBJECT);
    assertThat(MailpitClient.messagesTo(user.email())).hasSize(1);
    verify(tokenIn(first)).andExpect(jsonPath("$.code").value("INVALID_TOKEN"));
    verify(tokenIn(mails.getFirst()))
        .andExpect(jsonPath("$.result").value("email_changed"))
        .andExpect(jsonPath("$.email").value(newEmail));
    // 変更が済んで確認済みなので、もう再送できない
    resend(user).andExpect(jsonPath("$.code").value("ALREADY_VERIFIED"));
  }

  @Test
  void 未確認で変更の確認待ちのときに再送すると_今のアドレスではなく新しいアドレスに送る() throws Exception {
    User user = signup();
    awaitMails(user.email(), 1);
    String newEmail = newAddress();
    change(user, newEmail, PASSWORD);
    awaitMails(newEmail, 1);

    resend(user).andExpect(status().isAccepted());

    Mail resent = awaitMails(newEmail, 2).getFirst();
    assertThat(MailpitClient.messagesTo(user.email())).hasSize(1);
    verify(tokenIn(resent)).andExpect(jsonPath("$.result").value("email_changed"));
    me(user).andExpect(jsonPath("$.emailVerified").value(true));
  }

  /** docs/test-plan.md 4.6。4通送ったアドレスに、A-10 と A-07 を同時に送っても、送るのは1通だけ（合計5通） */
  @Test
  void 四通送ったアドレスに変更の申請と再送を同時にしても_送るのは1通だけ() throws Exception {
    User user = signup();
    User other = signup();
    String newEmail = newAddress();
    change(user, newEmail, PASSWORD).andExpect(status().isAccepted());
    awaitMails(newEmail, 1);
    for (int i = 0; i < 3; i++) {
      mailSendLogRepository.insert(newEmail, MailType.VERIFY_EMAIL, OffsetDateTime.now(clock));
    }

    List<Integer> statuses =
        together(
            () -> resend(user).andReturn().getResponse().getStatus(),
            () -> change(other, newEmail, PASSWORD).andReturn().getResponse().getStatus());

    assertThat(statuses).containsExactlyInAnyOrder(202, 429);
    assertThat(
            mailSendLogRepository.countSentAfter(newEmail, OffsetDateTime.now(clock).minusHours(1)))
        .isEqualTo(5);
  }

  @Test
  void ログインしていなければ401() throws Exception {
    mockMvc
        .perform(
            post("/api/account/email")
                .contentType(MediaType.APPLICATION_JSON)
                .content(json(Map.of("newEmail", newAddress(), "password", PASSWORD))))
        .andExpect(status().isUnauthorized());
  }

  // ===== 道具 =====

  private static String newAddress() {
    return "ec_new_"
        + SEQUENCE.incrementAndGet()
        + "_"
        + (System.nanoTime() % 10_000)
        + "@example.com";
  }

  private User signup() throws Exception {
    return signupWith(
        "ec_" + SEQUENCE.incrementAndGet() + "_" + (System.nanoTime() % 10_000) + "@example.com");
  }

  private User signupWith(String email) throws Exception {
    String username = "ec_" + SEQUENCE.incrementAndGet() + "_" + (System.nanoTime() % 1_000);
    String body =
        mockMvc
            .perform(
                post("/api/auth/signup")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        json(
                            Map.of(
                                "username",
                                username,
                                "displayName",
                                "表示名",
                                "email",
                                email,
                                "password",
                                PASSWORD))))
            .andExpect(status().isCreated())
            .andReturn()
            .getResponse()
            .getContentAsString();
    return new User(email, objectMapper.readTree(body).get("accessToken").asString());
  }

  private ResultActions change(User user, String newEmail, String password) throws Exception {
    return mockMvc.perform(
        post("/api/account/email")
            .header(HttpHeaders.AUTHORIZATION, user.bearer())
            .contentType(MediaType.APPLICATION_JSON)
            .content(json(Map.of("newEmail", newEmail, "password", password))));
  }

  private ResultActions resend(User user) throws Exception {
    return mockMvc.perform(
        post("/api/account/email-verification").header(HttpHeaders.AUTHORIZATION, user.bearer()));
  }

  private ResultActions verify(String token) throws Exception {
    return mockMvc.perform(
        post("/api/auth/email-verification")
            .contentType(MediaType.APPLICATION_JSON)
            .content(json(Map.of("token", token))));
  }

  private ResultActions me(User user) throws Exception {
    return mockMvc.perform(get("/api/auth/me").header(HttpHeaders.AUTHORIZATION, user.bearer()));
  }

  private ResultActions login(String email) throws Exception {
    return mockMvc.perform(
        post("/api/auth/login")
            .contentType(MediaType.APPLICATION_JSON)
            .content(json(Map.of("email", email, "password", PASSWORD))));
  }

  private String json(Object value) throws Exception {
    return objectMapper.writeValueAsString(value);
  }

  /** 処理を同時に始め、結果を始めた順に返す */
  @SafeVarargs
  private static List<Integer> together(Callable<Integer>... calls) throws Exception {
    CountDownLatch start = new CountDownLatch(1);
    try (ExecutorService executor = Executors.newFixedThreadPool(calls.length)) {
      List<Future<Integer>> results = new ArrayList<>();
      for (Callable<Integer> call : calls) {
        results.add(
            executor.submit(() -> {
              start.await();
              return call.call();
            }));
      }
      start.countDown();
      List<Integer> statuses = new ArrayList<>();
      for (Future<Integer> result : results) {
        statuses.add(result.get());
      }
      return statuses;
    }
  }

  /** 宛先にメールが count 通届くまで待ち、新しい順に返す */
  private static List<Mail> awaitMails(String email, int count) {
    return await()
        .atMost(Duration.ofSeconds(5))
        .until(() -> MailpitClient.messagesTo(email), mails -> mails.size() >= count);
  }

  private static String tokenIn(Mail mail) {
    Matcher matcher = LINK.matcher(mail.text());
    assertThat(matcher.find()).as("本文にリンクがある：%s", mail.text()).isTrue();
    return matcher.group(1);
  }

  private record User(String email, String accessToken) {
    String bearer() {
      return "Bearer " + accessToken;
    }
  }
}
