package com.okimoto.fitlog.user.controller;

import com.okimoto.fitlog.auth.config.AuthenticatedUser;
import com.okimoto.fitlog.follow.controller.FollowController;
import com.okimoto.fitlog.image.service.ImageUrls;
import com.okimoto.fitlog.user.service.UserSearchService;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * ユーザー検索の API（docs/api.md A-83）。URL がプロフィール（{@code /api/users/{username}}）と同じ形なので、{@code search}
 * はユーザー名に使えない（新規登録で止めている）
 */
@RestController
public class UserSearchController {

  private final UserSearchService userSearchService;
  private final ImageUrls imageUrls;

  public UserSearchController(UserSearchService userSearchService, ImageUrls imageUrls) {
    this.userSearchService = userSearchService;
    this.imageUrls = imageUrls;
  }

  /** A-83 ユーザー検索。q が空なら最近参加したユーザー。行の形はフォロー一覧と同じ */
  @GetMapping("/api/users/search")
  public FollowController.UserListPage search(
      @AuthenticationPrincipal AuthenticatedUser user,
      @RequestParam(required = false) String q,
      @RequestParam(required = false) String cursor) {
    return FollowController.UserListPage.from(
        userSearchService.search(user.id(), q, cursor), imageUrls::iconUrlOf);
  }
}
