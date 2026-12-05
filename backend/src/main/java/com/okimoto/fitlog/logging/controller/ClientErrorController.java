package com.okimoto.fitlog.logging.controller;

import com.okimoto.fitlog.auth.config.AuthenticatedUser;
import jakarta.validation.Valid;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.spi.LoggingEventBuilder;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 画面で起きたエラーを受け取ってログに残す（A-130。前回の SNS アプリの A-90 と同じ決まり）。
 *
 * <ul>
 *   <li>ログインの画面で起きたエラーも知りたいので、ログインなしで送れる。ログイン中ならユーザー ID も残す
 *   <li>誰でも送れるので、偽の報告をたくさん送られてもエラーの監視が鳴らないよう、ERROR ではなく WARN にする
 *   <li>URL の検索条件・後ろの部分（? と # 以降）は、画面側でも除いて送るが、念のためここでも切る（検索のキーワードを残さない）
 * </ul>
 */
@RestController
public class ClientErrorController {

  private static final Logger log = LoggerFactory.getLogger(ClientErrorController.class);
  static final int USER_AGENT_MAX = 300;

  /** A-130 画面で起きたエラーの報告 */
  @PostMapping("/api/client-errors")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void report(
      @AuthenticationPrincipal AuthenticatedUser user,
      @Valid @RequestBody ClientErrorReport report,
      @RequestHeader(name = HttpHeaders.USER_AGENT, required = false) String userAgent) {
    String path = withoutQuery(report.path());
    LoggingEventBuilder event =
        log.atWarn()
            .addKeyValue("event.action", "client_error")
            .addKeyValue("error.type", report.kind())
            .addKeyValue("error.message", report.message())
            .addKeyValue("url.path", path);
    if (user != null) {
      event = event.addKeyValue("user.id", user.id());
    }
    if (report.stack() != null) {
      event = event.addKeyValue("error.stack_trace", report.stack());
    }
    if (userAgent != null) {
      event = event.addKeyValue("user_agent.original", truncate(userAgent, USER_AGENT_MAX));
    }
    event.log("画面でエラーが起きました（{} {}）: {}", report.kind(), path, report.message());
  }

  private static String withoutQuery(String path) {
    int end = path.length();
    for (char c : new char[] {'?', '#'}) {
      int index = path.indexOf(c);
      if (index >= 0) {
        end = Math.min(end, index);
      }
    }
    return path.substring(0, end);
  }

  private static String truncate(String value, int max) {
    return value.length() <= max ? value : value.substring(0, max);
  }
}
