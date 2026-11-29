package com.okimoto.fitlog.search.calc;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;

/** ハッシュタグの取り出し（docs/features.md「ハッシュタグの形」「ハッシュタグの同一視」、docs/test-plan.md 5.1 の境界値・5.10 の文字の正規化） */
class HashtagRulesTest {

  @ParameterizedTest
  @NullAndEmptySource
  void ひとことがなければ空(String body) {
    assertThat(HashtagRules.extract(body)).isEmpty();
  }

  @Test
  void 文字_数字_アンダーバー_長音を取り出し_空白や記号で区切る() {
    assertThat(HashtagRules.extract("今日は #脚トレ と #ベンチ_100kg、#ランニングー！ #2026年"))
        .containsExactly("脚トレ", "ベンチ_100kg", "ランニングー", "2026年");
  }

  @Test
  void 先頭や改行のあとのハッシュタグも取り出す() {
    assertThat(HashtagRules.extract("#朝トレ\n#胸の日")).containsExactly("朝トレ", "胸の日");
  }

  @ParameterizedTest(name = "{0} → {1}")
  @CsvSource({
    // 全角の ＃ と英数字は、NFKC で半角にそろえる。英字は小文字にそろえる
    "＃ＡＢＣ,         abc",
    "#Leg_Day,        leg_day",
    // 半角カナは全角にそろえる
    "#ﾍﾞﾝﾁ,           ベンチ",
    "#ー,             ー",
    "#_,              _",
  })
  void 正規化して取り出す(String body, String expected) {
    assertThat(HashtagRules.extract(body)).containsExactly(expected);
  }

  @Test
  void 三十文字までは取り出し_三十一文字以上続く語は先頭の三十文字も取り出さない() {
    String thirty = "あ".repeat(30);
    String thirtyOne = "い".repeat(31);

    assertThat(HashtagRules.extract("#" + thirty)).containsExactly(thirty);
    assertThat(HashtagRules.extract("#" + thirtyOne + " #次")).containsExactly("次");
  }

  @ParameterizedTest(name = "{0}")
  @CsvSource(
      delimiter = '|',
      value = {
        // 直前が文字・数字・アンダーバーなら、ハッシュタグにしない
        "abc#tag",
        "日本#語",
        "1#2",
        "_#x",
        // # だけ、# のあとが記号・絵文字
        "#",
        "# 空白",
        "#！",
        "#💪",
      })
  void ハッシュタグにならない(String body) {
    assertThat(HashtagRules.extract(body)).isEmpty();
  }

  @Test
  void 記号や絵文字の直後の_シャープからは取り出す_続く絵文字で区切る() {
    assertThat(HashtagRules.extract("💪#筋トレ💪 「#脚」 ##二重")).containsExactly("筋トレ", "脚", "二重");
  }

  @Test
  void 同じハッシュタグは1つにまとめ_出てきた順に十個まで() {
    String eleven =
        IntStream.rangeClosed(1, 11)
            .mapToObj(i -> "#t" + i)
            .reduce("#T1 #t1", (a, b) -> a + " " + b);

    List<String> tags = HashtagRules.extract(eleven);

    assertThat(tags).hasSize(10).first().isEqualTo("t1");
    assertThat(tags).last().isEqualTo("t10");
  }

  @ParameterizedTest(name = "{0} → {1}")
  @CsvSource({"脚トレ, 脚トレ", "ＬｅｇＤａｙ, legday", "ﾍﾞﾝﾁ, ベンチ"})
  void 検索の条件のハッシュタグも同じ形にそろえる(String name, String expected) {
    assertThat(HashtagRules.normalize(name)).isEqualTo(expected);
  }
}
