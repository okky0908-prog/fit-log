package com.okimoto.fitlog.search.service;

import com.okimoto.fitlog.common.calc.Cursor;
import com.okimoto.fitlog.common.controller.ApiError.FieldError;
import com.okimoto.fitlog.common.controller.ApiException;
import com.okimoto.fitlog.common.controller.ErrorCode;
import com.okimoto.fitlog.common.service.CursorParams;
import com.okimoto.fitlog.search.calc.HashtagRules;
import com.okimoto.fitlog.search.repository.HashtagRepository;
import com.okimoto.fitlog.timeline.service.TimelineService;
import com.okimoto.fitlog.workout.repository.WorkoutCardRepository;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 投稿の検索（F-25〜F-27、docs/api.md A-54）と、自分がよく使うハッシュタグ（A-55） */
@Service
public class SearchService {

  /** キーワードの長さの上限（前後の空白を除いたあと） */
  static final int KEYWORD_MAX_LENGTH = 50;

  /** よく使うハッシュタグを数える、自分の直近の記録の数 */
  static final int RECENT_WORKOUTS = 50;

  /** よく使うハッシュタグの数 */
  static final int MOST_USED_LIMIT = 10;

  private final WorkoutCardRepository workoutCardRepository;
  private final HashtagRepository hashtagRepository;
  private final TimelineService timelineService;

  public SearchService(
      WorkoutCardRepository workoutCardRepository,
      HashtagRepository hashtagRepository,
      TimelineService timelineService) {
    this.workoutCardRepository = workoutCardRepository;
    this.hashtagRepository = hashtagRepository;
    this.timelineService = timelineService;
  }

  /**
   * A-54 投稿の検索。キーワード（前後の空白を除いて1〜50文字）・ハッシュタグ（# なし。正規化して探す）・種目を1つ以上指定する。
   * 空・空白だけの値は、指定していないものとみなす。1つもなければ 400（field は q）
   */
  @Transactional(readOnly = true)
  public TimelineService.Page search(
      long me, String q, String tag, Long exerciseId, String cursor) {
    String keyword = blankToNull(q);
    String hashtag = blankToNull(tag);
    if (keyword == null && hashtag == null && exerciseId == null) {
      throw invalid("キーワード・ハッシュタグ・種目のどれかを指定してください");
    }
    if (keyword != null && keyword.codePointCount(0, keyword.length()) > KEYWORD_MAX_LENGTH) {
      throw invalid("キーワードは1〜50文字で入力してください");
    }
    Cursor.Position after = CursorParams.position(cursor);
    return timelineService.page(
        workoutCardRepository.search(
            me,
            keyword,
            hashtag == null ? null : HashtagRules.normalize(hashtag),
            exerciseId,
            after,
            TimelineService.PAGE_SIZE + 1),
        last -> Cursor.encode(last.createdAt(), last.id()));
  }

  /** A-55 自分がよく使うハッシュタグ（直近50件の記録から、多い順に10個まで） */
  @Transactional(readOnly = true)
  public List<String> mostUsedHashtags(long me) {
    return hashtagRepository.mostUsed(me, RECENT_WORKOUTS, MOST_USED_LIMIT);
  }

  private static String blankToNull(String value) {
    if (value == null) {
      return null;
    }
    String trimmed = value.strip();
    return trimmed.isEmpty() ? null : trimmed;
  }

  private static ApiException invalid(String message) {
    return new ApiException(ErrorCode.VALIDATION_FAILED, List.of(new FieldError("q", message)));
  }
}
