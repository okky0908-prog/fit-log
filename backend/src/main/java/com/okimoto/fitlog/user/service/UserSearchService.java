package com.okimoto.fitlog.user.service;

import com.okimoto.fitlog.common.calc.Cursor;
import com.okimoto.fitlog.common.controller.ApiError.FieldError;
import com.okimoto.fitlog.common.controller.ApiException;
import com.okimoto.fitlog.common.controller.ErrorCode;
import com.okimoto.fitlog.common.service.CursorParams;
import com.okimoto.fitlog.follow.repository.FollowUserRow;
import com.okimoto.fitlog.follow.service.FollowService;
import com.okimoto.fitlog.user.calc.UserSearchRules;
import com.okimoto.fitlog.user.repository.UserSearchRepository;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** ユーザー検索（F-70）と、最近参加したユーザー（F-71）。docs/api.md A-83 */
@Service
public class UserSearchService {

  private final UserSearchRepository repository;

  public UserSearchService(UserSearchRepository repository) {
    this.repository = repository;
  }

  /**
   * A-83 ユーザー検索。キーワード（前後の空白と先頭の @ を除いたもの）が空なら、最近参加したユーザー。51文字以上なら 400（field は q）。
   * カーソルはキーワードの有無で形が違い、取り違えたら 400（field は cursor）
   */
  @Transactional(readOnly = true)
  public FollowService.Page search(long me, String q, String cursor) {
    String keyword = UserSearchRules.keyword(q);
    if (keyword.codePointCount(0, keyword.length()) > UserSearchRules.KEYWORD_MAX_LENGTH) {
      throw new ApiException(
          ErrorCode.VALIDATION_FAILED, List.of(new FieldError("q", "キーワードは50文字以内で入力してください")));
    }
    int size = FollowService.PAGE_SIZE;
    if (keyword.isEmpty()) {
      List<FollowUserRow> rows = repository.newest(me, CursorParams.position(cursor), size + 1);
      return page(rows, last -> Cursor.encode(last.sortedAt(), last.id()));
    }
    List<FollowUserRow> rows =
        repository.search(me, keyword, CursorParams.rankedPosition(cursor), size + 1);
    return page(
        rows,
        last ->
            Cursor.encodeRanked(
                UserSearchRules.rank(last.username(), keyword),
                last.username().toLowerCase(java.util.Locale.ROOT)));
  }

  private static FollowService.Page page(
      List<FollowUserRow> rows, java.util.function.Function<FollowUserRow, String> cursorOf) {
    int size = FollowService.PAGE_SIZE;
    if (rows.size() <= size) {
      return new FollowService.Page(rows, null);
    }
    List<FollowUserRow> items = rows.subList(0, size);
    return new FollowService.Page(items, cursorOf.apply(items.getLast()));
  }
}
