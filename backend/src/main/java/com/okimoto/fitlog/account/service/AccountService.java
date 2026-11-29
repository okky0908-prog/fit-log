package com.okimoto.fitlog.account.service;

import com.okimoto.fitlog.follow.service.FollowRequestService;
import com.okimoto.fitlog.jooq.tables.records.UsersRecord;
import com.okimoto.fitlog.user.repository.UserRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** アカウントの設定（docs/api.md A-13）。今は鍵アカウントの切り替え（F-53）だけ。単位の切り替え（F-63）は段階 5 で足す */
@Service
public class AccountService {

  private final UserRepository userRepository;
  private final FollowRequestService followRequestService;

  public AccountService(UserRepository userRepository, FollowRequestService followRequestService) {
    this.userRepository = userRepository;
    this.followRequestService = followRequestService;
  }

  /**
   * 設定を変える。送った項目だけを変え、同じ値を送ってもエラーにしない。
   *
   * <p>鍵アカウントをやめたら、承認待ちのリクエストをすべて承認する。ユーザーの行をロックしてから変えるので、同時に来たフォロー（行を FOR SHARE
   * で読む）は、やめ終わってから「鍵アカウントでない」として承認済みで作られ、承認待ちが残らない
   *
   * @param isPrivate 鍵アカウントにするか。null なら変えない
   * @return 変えたあとのユーザー
   */
  @Transactional
  public UsersRecord updateSettings(long me, Boolean isPrivate) {
    userRepository.lockById(me);
    if (isPrivate != null) {
      userRepository.updatePrivacy(me, isPrivate);
      if (!isPrivate) {
        followRequestService.approveAll(me);
      }
    }
    return userRepository.findById(me).orElseThrow();
  }
}
