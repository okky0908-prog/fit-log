package com.okimoto.fitlog.search.calc;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * ハッシュタグの取り出しと正規化（docs/features.md「投稿の検索」の決まり）。
 *
 * <ul>
 *   <li>形：{@code #} の後に、文字（日本語・英字。{@code ー} を含む）・数字・{@code _} が1〜30文字続くもの。31文字以上続く語は、先頭の30文字も取り出さない
 *   <li>{@code #} の直前が文字・数字・{@code _} なら、ハッシュタグにしない（{@code abc#tag}）。絵文字・記号は区切りになる
 *   <li>同一視：ひとこと全体を NFKC で正規化してから取り出し（全角の {@code ＃}・英数字は半角に、半角カナは全角になる）、英字を小文字にそろえる
 *   <li>同じハッシュタグは1つにまとめ、出てきた順に10個まで
 * </ul>
 *
 * 画面のリンク（docs/screens.md「投稿カード」）も同じ決まりで作る
 */
public final class HashtagRules {

  /** 1投稿のハッシュタグの数の上限 */
  public static final int MAX_PER_WORKOUT = 10;

  /** ハッシュタグの名前の長さの上限（文字の数） */
  public static final int MAX_LENGTH = 30;

  /** ハッシュタグに使える文字（文字・結合文字・数字・_） */
  private static final String WORD = "[\\p{L}\\p{M}\\p{Nd}_]";

  /** 直前が使える文字でない # と、その後に続く使える文字（できるだけ長く取る） */
  private static final Pattern HASHTAG = Pattern.compile("(?<!" + WORD + ")#(" + WORD + "+)");

  private HashtagRules() {}

  /**
   * ひとことから取り出したハッシュタグ。
   *
   * @param body ひとこと。null でもよい
   * @return 正規化した名前（# なし）。重ねず、出てきた順に10個まで
   */
  public static List<String> extract(String body) {
    if (body == null || body.isEmpty()) {
      return List.of();
    }
    Set<String> names = new LinkedHashSet<>();
    Matcher matcher = HASHTAG.matcher(Normalizer.normalize(body, Normalizer.Form.NFKC));
    while (matcher.find() && names.size() < MAX_PER_WORKOUT) {
      String name = matcher.group(1);
      if (name.codePointCount(0, name.length()) <= MAX_LENGTH) {
        names.add(name.toLowerCase(Locale.ROOT));
      }
    }
    return new ArrayList<>(names);
  }

  /** ハッシュタグの名前を、同じものとみなす形にそろえる（NFKC・英字は小文字）。検索の条件（A-54 の tag）に使う */
  public static String normalize(String name) {
    return Normalizer.normalize(name, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
  }
}
