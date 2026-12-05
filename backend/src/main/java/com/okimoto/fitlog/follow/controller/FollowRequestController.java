package com.okimoto.fitlog.follow.controller;

import com.okimoto.fitlog.auth.config.AuthenticatedUser;
import com.okimoto.fitlog.follow.service.FollowRequestService;
import com.okimoto.fitlog.image.service.ImageUrls;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** フォローのリクエストの API（docs/api.md A-74〜A-76）。行の形はフォロー一覧（A-72・A-73）と同じ */
@RestController
@RequestMapping("/api/follow-requests")
public class FollowRequestController {

  private final FollowRequestService followRequestService;
  private final ImageUrls imageUrls;

  public FollowRequestController(FollowRequestService followRequestService, ImageUrls imageUrls) {
    this.followRequestService = followRequestService;
    this.imageUrls = imageUrls;
  }

  /** A-74 自分へのリクエスト一覧 */
  @GetMapping
  public FollowController.UserListPage list(
      @AuthenticationPrincipal AuthenticatedUser user,
      @RequestParam(required = false) String cursor) {
    return FollowController.UserListPage.from(
        followRequestService.list(user.id(), cursor), imageUrls::iconUrlOf);
  }

  /** A-75 承認 */
  @PostMapping("/{username}/approve")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void approve(
      @AuthenticationPrincipal AuthenticatedUser user, @PathVariable String username) {
    followRequestService.approve(user.id(), username);
  }

  /** A-76 拒否 */
  @DeleteMapping("/{username}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void reject(
      @AuthenticationPrincipal AuthenticatedUser user, @PathVariable String username) {
    followRequestService.reject(user.id(), username);
  }
}
