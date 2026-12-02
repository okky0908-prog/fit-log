package com.okimoto.fitlog.account.service;

import com.okimoto.fitlog.common.controller.ApiError.FieldError;
import com.okimoto.fitlog.common.controller.ApiException;
import com.okimoto.fitlog.common.controller.ErrorCode;
import com.okimoto.fitlog.follow.service.FollowRequestService;
import com.okimoto.fitlog.jooq.tables.records.UsersRecord;
import com.okimoto.fitlog.user.repository.UserRepository;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** アカウントの設定（docs/api.md A-13）。単位の切り替え（F-63）と鍵アカウントの切り替え（F-53） */
@Service
public class AccountService {

  private static final Set<String> WEIGHT_UNITS = Set.of("kg", "lb");
  private static final Set<String> DISTANCE_UNITS = Set.of("km", "mi");

  private final UserRepository userRepository;
  private final FollowRequestService followRequestService;

  public AccountService(UserRepository userRepository, FollowRequestService followRequestService) {
    this.userRepository = userRepository;
    this.followRequestService = followRequestService;
  }

  /** A-13 で変えられる設定。null の項目は変えない */
  public record Settings(String weightUnit, String distanceUnit, Boolean isPrivate) {}

  /**
   * 設定を変える。送った項目だけを変え、同じ値を送ってもエラーにしない。単位が決まった値でなければ、何も変えずに 400 にする。
   *
   * <p>鍵アカウントをやめたら、承認待ちのリクエストをすべて承認する。ユーザーの行をロックしてから変えるので、同時に来たフォロー（行を FOR SHARE
   * で読む）は、やめ終わってから「鍵アカウントでない」として承認済みで作られ、承認待ちが残らない
   *
   * @return 変えたあとのユーザー
   */
  @Transactional
  public UsersRecord updateSettings(long me, Settings settings) {
    validate(settings);
    userRepository.lockById(me);
    if (settings.weightUnit() != null) {
      userRepository.updateWeightUnit(me, settings.weightUnit());
    }
    if (settings.distanceUnit() != null) {
      userRepository.updateDistanceUnit(me, settings.distanceUnit());
    }
    if (settings.isPrivate() != null) {
      userRepository.updatePrivacy(me, settings.isPrivate());
      if (!settings.isPrivate()) {
        followRequestService.approveAll(me);
      }
    }
    return userRepository.findById(me).orElseThrow();
  }

  private static void validate(Settings settings) {
    List<FieldError> errors = new ArrayList<>();
    if (settings.weightUnit() != null && !WEIGHT_UNITS.contains(settings.weightUnit())) {
      errors.add(new FieldError("weightUnit", "重量の単位を選んでください"));
    }
    if (settings.distanceUnit() != null && !DISTANCE_UNITS.contains(settings.distanceUnit())) {
      errors.add(new FieldError("distanceUnit", "距離の単位を選んでください"));
    }
    if (!errors.isEmpty()) {
      throw new ApiException(ErrorCode.VALIDATION_FAILED, errors);
    }
  }
}
