package com.okimoto.fitlog.account.service;

import com.okimoto.fitlog.auth.service.CurrentPasswordChecker;
import com.okimoto.fitlog.common.controller.ApiException;
import com.okimoto.fitlog.common.controller.ErrorCode;
import com.okimoto.fitlog.image.service.ImageStorage;
import com.okimoto.fitlog.jooq.tables.records.UsersRecord;
import com.okimoto.fitlog.logging.service.AuditLog;
import com.okimoto.fitlog.user.repository.UserRepository;
import com.okimoto.fitlog.workout.repository.WorkoutRepository;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;

/**
 * 退会（A-12。F-09）。ユーザーの行を消すと、関係する行はすべて外部キーの ON DELETE CASCADE で消える（docs/database.md「削除で一緒に消えるもの」）。
 *
 * <p>S3 の画像（記録の画像・アイコン）は、行を消す前にキーを集めておき、保存が確定したあとに別のスレッドで消す（取り消されたら消さない）
 */
@Service
public class AccountDeletionService {

  private final UserRepository userRepository;
  private final WorkoutRepository workoutRepository;
  private final CurrentPasswordChecker currentPasswordChecker;
  private final ImageStorage imageStorage;
  private final TransactionOperations transactionOperations;

  public AccountDeletionService(
      UserRepository userRepository,
      WorkoutRepository workoutRepository,
      CurrentPasswordChecker currentPasswordChecker,
      ImageStorage imageStorage,
      TransactionOperations transactionOperations) {
    this.userRepository = userRepository;
    this.workoutRepository = workoutRepository;
    this.currentPasswordChecker = currentPasswordChecker;
    this.imageStorage = imageStorage;
    this.transactionOperations = transactionOperations;
  }

  /**
   * @throws ApiException パスワードが違う（400 INCORRECT_PASSWORD）
   */
  public void delete(long me, String password) {
    UsersRecord user =
        userRepository.findById(me).orElseThrow(() -> new ApiException(ErrorCode.UNAUTHENTICATED));
    currentPasswordChecker.check(user, password);
    transactionOperations.executeWithoutResult(status -> {
      // ユーザーの行をロックしてから画像を集める。同時に記録を作っている途中なら、その保存が終わるのを待つ（記録の行の外部キーの確認がユーザーの行を
      // FOR KEY SHARE で読むため）。ロックのあとに作ろうとした記録は、ユーザーの行がなくなって保存が取り消され、その画像も消える
      userRepository.lockById(me);
      List<String> imageKeys = new ArrayList<>(workoutRepository.findImageKeysOfUser(me));
      userRepository.findById(me).map(UsersRecord::getIconKey).ifPresent(imageKeys::add);
      userRepository.delete(me);
      imageKeys.forEach(imageStorage::discardAfterCommit);
    });
    AuditLog.accountDeleted(me);
  }
}
