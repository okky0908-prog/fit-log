package com.okimoto.fitlog.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.okimoto.fitlog.support.TestcontainersConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.test.context.ActiveProfiles;

/**
 * Spring Security の既定のユーザーを作らない。
 *
 * <p>ログインは JWT（{@code JwtAuthenticationFilter}）で行うので、既定のユーザー（user
 * と、起動のたびに作るパスワード）は使わない。作られると、そのパスワードが起動のたびにログ（本番は CloudWatch Logs）に出る（docs/observability.md「3.5
 * 出さない情報」）
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@ActiveProfiles("test")
class DefaultUserTest {

  @Autowired private ApplicationContext context;

  @Test
  void 既定のユーザーとパスワードを作らない() {
    assertThat(context.getBeanNamesForType(UserDetailsService.class)).isEmpty();
  }
}
