package com.okimoto.fitlog;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration;

/**
 * FIT LOG のバックエンドの入口。
 *
 * <p>Spring Security の既定のユーザー（{@link UserDetailsServiceAutoConfiguration}）は作らない。ログインは JWT
 * で行うので使わず、作ると起動のたびにパスワードがログに出るため（docs/observability.md「3.5 出さない情報」）
 */
@SpringBootApplication(exclude = UserDetailsServiceAutoConfiguration.class)
public class FitLogApplication {

  public static void main(String[] args) {
    SpringApplication.run(FitLogApplication.class, args);
  }
}
