package com.okimoto.fitlog.user.calc;

import java.util.Locale;

/**
 * ユーザー検索のキーワードと並び順（docs/api.md A-83。前回の SNS アプリの A-70 と同じ決まり）。
 *
 * <p>キーワードは、前後の空白と先頭の {@code @} を1つ除き、英字を小文字にそろえる。並び順は、ユーザー名の完全一致 → 前方一致 → それ以外。
 * 完全一致は前方一致の1つで、同じ順位の中のユーザー名の順で必ず先頭に来るので、一致の度合いは2段（0：前方一致、1：それ以外）で足りる
 */
public final class UserSearchRules {

  /** キーワードの長さの上限（前後の空白と先頭の @ を除いたあと） */
  public static final int KEYWORD_MAX_LENGTH = 50;

  /** LIKE で特別な文字（% _）を普通の文字にするための文字 */
  public static final char LIKE_ESCAPE = '\\';

  private UserSearchRules() {}

  /** 探す語。前後の空白と先頭の @ を1つ除き、英字を小文字にそろえる。null・空になったら空文字 */
  public static String keyword(String q) {
    if (q == null) {
      return "";
    }
    String trimmed = q.strip();
    if (trimmed.startsWith("@")) {
      trimmed = trimmed.substring(1).strip();
    }
    return trimmed.toLowerCase(Locale.ROOT);
  }

  /** 一致の度合い（0：ユーザー名が前方一致〈完全一致を含む〉、1：それ以外） */
  public static int rank(String username, String keyword) {
    return username.toLowerCase(Locale.ROOT).startsWith(keyword) ? 0 : 1;
  }

  /** LIKE の特別な文字（% _ \）に {@link #LIKE_ESCAPE} を付けた語 */
  public static String escapeLike(String keyword) {
    StringBuilder escaped = new StringBuilder();
    for (char c : keyword.toCharArray()) {
      if (c == '%' || c == '_' || c == LIKE_ESCAPE) {
        escaped.append(LIKE_ESCAPE);
      }
      escaped.append(c);
    }
    return escaped.toString();
  }
}
