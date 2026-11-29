package com.okimoto.fitlog.user.calc;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** ユーザー検索のキーワードと並び順（docs/api.md A-83、docs/test-plan.md 5.1 のユーザー検索のキーワード） */
class UserSearchRulesTest {

  @ParameterizedTest(name = "[{0}] → [{1}]")
  @CsvSource(
      nullValues = "null",
      value = {
        "null,        ''",
        "'',          ''",
        "'   ',       ''",
        "@,           ''",
        "' @ ',       ''",
        "@Yamada,     yamada",
        "'  @yama  ', yama",
        // 先頭の @ は1つだけ除く
        "@@yama,      @yama",
        "山田,         山田",
      })
  void 前後の空白と先頭のアットを1つ除き_小文字にそろえる(String q, String expected) {
    assertThat(UserSearchRules.keyword(q)).isEqualTo(expected);
  }

  /** 完全一致は前方一致と同じ度合い（同じ順位の中のユーザー名の順で、必ず先頭に来る） */
  @ParameterizedTest(name = "{0} を {1} で探す → {2}")
  @CsvSource({
    "yamada, yamada, 0",
    "Yamada, yamada, 0",
    "yamada_dev, yamada, 0",
    "x_yamada, yamada, 1"
  })
  void 前方一致は0_それ以外は1(String username, String keyword, int expected) {
    assertThat(UserSearchRules.rank(username, keyword)).isEqualTo(expected);
  }

  @ParameterizedTest(name = "{0} → {1}")
  @CsvSource({"100%, 100\\%", "a_b, a\\_b", "a\\b, a\\\\b", "山田, 山田"})
  void LIKEの特別な文字を普通の文字にする(String keyword, String expected) {
    assertThat(UserSearchRules.escapeLike(keyword)).isEqualTo(expected);
  }
}
