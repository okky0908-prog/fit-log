package com.okimoto.fitlog.account.service;

import com.okimoto.fitlog.auth.service.AuthResult;
import com.okimoto.fitlog.auth.service.AuthService;
import com.okimoto.fitlog.auth.service.CurrentPasswordChecker;
import com.okimoto.fitlog.auth.service.PasswordHashingGate;
import com.okimoto.fitlog.auth.service.RefreshTokenService;
import com.okimoto.fitlog.common.controller.ApiException;
import com.okimoto.fitlog.common.controller.ErrorCode;
import com.okimoto.fitlog.jooq.tables.records.UsersRecord;
import com.okimoto.fitlog.logging.service.AuditLog;
import com.okimoto.fitlog.user.repository.UserRepository;
import java.time.Clock;
import java.time.OffsetDateTime;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;

/**
 * パスワードの変更（A-11。F-07）。すべての端末のリフレッシュトークンを無効にしてから、変更した端末用の新しいトークンを発行する（変更した端末だけログインしたまま）。
 *
 * <p>照合とハッシュの計算は時間がかかるので、DB の接続を持つ前に済ませる
 */
@Service
public class PasswordChangeService {

  private final UserRepository userRepository;
  private final CurrentPasswordChecker currentPasswordChecker;
  private final PasswordEncoder passwordEncoder;
  private final PasswordHashingGate passwordHashingGate;
  private final RefreshTokenService refreshTokenService;
  private final AuthService authService;
  private final TransactionOperations transactionOperations;
  private final Clock clock;

  public PasswordChangeService(
      UserRepository userRepository,
      CurrentPasswordChecker currentPasswordChecker,
      PasswordEncoder passwordEncoder,
      PasswordHashingGate passwordHashingGate,
      RefreshTokenService refreshTokenService,
      AuthService authService,
      TransactionOperations transactionOperations,
      Clock clock) {
    this.userRepository = userRepository;
    this.currentPasswordChecker = currentPasswordChecker;
    this.passwordEncoder = passwordEncoder;
    this.passwordHashingGate = passwordHashingGate;
    this.refreshTokenService = refreshTokenService;
    this.authService = authService;
    this.transactionOperations = transactionOperations;
    this.clock = clock;
  }

  /**
   * @param newPassword 入力の決まり（8〜72文字・72バイトまで）を確かめたあとのパスワード
   * @return 変更した端末用の新しいトークン
   * @throws ApiException 今のパスワードが違う（400 INCORRECT_PASSWORD）
   */
  public AuthResult change(long me, String currentPassword, String newPassword) {
    UsersRecord user =
        userRepository.findById(me).orElseThrow(() -> new ApiException(ErrorCode.UNAUTHENTICATED));
    currentPasswordChecker.check(user, currentPassword);
    String passwordHash = passwordHashingGate.run(() -> passwordEncoder.encode(newPassword));
    AuthResult result =
        transactionOperations.execute(status -> {
          userRepository.updatePasswordHash(me, passwordHash, OffsetDateTime.now(clock));
          refreshTokenService.revokeAll(me);
          return authService.issueTokens(user);
        });
    AuditLog.passwordChanged(me);
    return result;
  }
}
