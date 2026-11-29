package com.okimoto.fitlog.follow.service;

import com.okimoto.fitlog.common.calc.Cursor;
import com.okimoto.fitlog.common.controller.ApiException;
import com.okimoto.fitlog.common.controller.ErrorCode;
import com.okimoto.fitlog.common.service.CursorParams;
import com.okimoto.fitlog.follow.repository.FollowRepository;
import com.okimoto.fitlog.notification.repository.NotificationRepository;
import com.okimoto.fitlog.notification.service.NotificationEvent;
import com.okimoto.fitlog.user.repository.UserRepository;
import java.time.Clock;
import java.time.OffsetDateTime;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 自分へのフォローのリクエストの一覧・承認・拒否（F-54〜F-56、docs/api.md A-74〜A-76）と、鍵アカウントをやめたときのすべての承認（F-53）。
 *
 * <p>承認したら、リクエストを出していた人に follow_accepted の通知を作り、自分が受け取っていた follow_request の通知を消す。拒否は相手に通知しない
 */
@Service
public class FollowRequestService {

  private final FollowRepository followRepository;
  private final UserRepository userRepository;
  private final NotificationRepository notificationRepository;
  private final ApplicationEventPublisher events;
  private final Clock clock;

  public FollowRequestService(
      FollowRepository followRepository,
      UserRepository userRepository,
      NotificationRepository notificationRepository,
      ApplicationEventPublisher events,
      Clock clock) {
    this.followRepository = followRepository;
    this.userRepository = userRepository;
    this.notificationRepository = notificationRepository;
    this.events = events;
    this.clock = clock;
  }

  /** A-74 自分へのリクエスト一覧（リクエストした日時の新しい順に20件ずつ） */
  @Transactional(readOnly = true)
  public FollowService.Page list(long me, String cursor) {
    Cursor.Position after = CursorParams.position(cursor);
    return FollowService.page(
        followRepository.findRequests(me, after, FollowService.PAGE_SIZE + 1));
  }

  /** A-75 承認。そのユーザーからのリクエストがなければ 404（同時に2回来たら、あとの方も 404） */
  @Transactional
  public void approve(long me, String username) {
    long requester = findRequester(username);
    if (!followRepository.accept(requester, me, OffsetDateTime.now(clock))) {
      throw new ApiException(ErrorCode.FOLLOW_REQUEST_NOT_FOUND);
    }
    notifyAccepted(me, requester);
  }

  /** A-76 拒否。リクエストを消し、follow_request の通知も消す。相手には通知しない */
  @Transactional
  public void reject(long me, String username) {
    long requester = findRequester(username);
    if (!followRepository.deletePending(requester, me)) {
      throw new ApiException(ErrorCode.FOLLOW_REQUEST_NOT_FOUND);
    }
    notificationRepository.deleteFromActor(me, requester, FollowService.FOLLOW_REQUEST);
  }

  /** 鍵アカウントをやめたときに、承認待ちのリクエストをすべて承認する。通知は1件ずつ承認したとき（A-75）と同じ。 呼ぶ側のトランザクションの中で、ユーザーの行をロックしてから呼ぶ */
  public void approveAll(long me) {
    for (long requester : followRepository.acceptAllPending(me, OffsetDateTime.now(clock))) {
      notifyAccepted(me, requester);
    }
  }

  private void notifyAccepted(long me, long requester) {
    notificationRepository.deleteFromActor(me, requester, FollowService.FOLLOW_REQUEST);
    events.publishEvent(new NotificationEvent(FollowService.FOLLOW_ACCEPTED, requester, me, null));
  }

  /** リクエストを出した人。いなければ、リクエストもないので 404（FOLLOW_REQUEST_NOT_FOUND） */
  private long findRequester(String username) {
    return userRepository
        .findByUsernameIgnoreCase(username)
        .orElseThrow(() -> new ApiException(ErrorCode.FOLLOW_REQUEST_NOT_FOUND))
        .getId();
  }
}
