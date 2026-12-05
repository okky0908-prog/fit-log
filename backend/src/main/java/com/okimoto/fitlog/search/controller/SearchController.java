package com.okimoto.fitlog.search.controller;

import com.okimoto.fitlog.auth.config.AuthenticatedUser;
import com.okimoto.fitlog.search.service.SearchService;
import com.okimoto.fitlog.timeline.controller.TimelineController;
import java.util.List;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 投稿の検索（docs/api.md A-54）と、自分がよく使うハッシュタグ（A-55） */
@RestController
public class SearchController {

  private final SearchService searchService;
  private final TimelineController timelineController;

  public SearchController(SearchService searchService, TimelineController timelineController) {
    this.searchService = searchService;
    this.timelineController = timelineController;
  }

  /** A-54 投稿の検索。結果はタイムラインと同じ形（投稿カード） */
  @GetMapping("/api/workouts/search")
  public TimelineController.WorkoutCardPage search(
      @AuthenticationPrincipal AuthenticatedUser user,
      @RequestParam(required = false) String q,
      @RequestParam(required = false) String tag,
      @RequestParam(required = false) Long exerciseId,
      @RequestParam(required = false) String cursor) {
    return timelineController.response(
        searchService.search(user.id(), q, tag, exerciseId, cursor), user.id());
  }

  /** A-55 自分がよく使うハッシュタグ（# なしの名前） */
  @GetMapping("/api/hashtags/mine")
  public List<String> mostUsedHashtags(@AuthenticationPrincipal AuthenticatedUser user) {
    return searchService.mostUsedHashtags(user.id());
  }
}
