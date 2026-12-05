package com.okimoto.fitlog.common.controller;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** パスワードの入力の決まり（8〜72文字・72バイトまで。新規登録・再設定・変更で同じ。docs/api.md A-01） */
class PasswordTest {

  record Input(@Password String password) {}

  private static ValidatorFactory factory;
  private static Validator validator;

  @BeforeAll
  static void setUp() {
    factory = Validation.buildDefaultValidatorFactory();
    validator = factory.getValidator();
  }

  @AfterAll
  static void tearDown() {
    factory.close();
  }

  private static List<String> messages(String password) {
    return validator.validate(new Input(password)).stream()
        .map(ConstraintViolation::getMessage)
        .sorted()
        .toList();
  }

  @ParameterizedTest
  @CsvSource({"8", "72"})
  void 境界の8文字と72文字は通る(int length) {
    assertThat(messages("a".repeat(length))).isEmpty();
  }

  @Test
  void 七文字は短すぎる() {
    assertThat(messages("a".repeat(7))).containsExactly("パスワードは8文字以上で入力してください");
  }

  @Test
  void 七十三文字は長すぎる() {
    assertThat(messages("a".repeat(73))).containsExactly("パスワードは72文字以内で入力してください");
  }

  @Test
  void 日本語24文字は72バイトで通り_25文字は72文字以内でも75バイトで通らない() {
    assertThat(messages("あ".repeat(24))).isEmpty();
    assertThat(messages("あ".repeat(25))).containsExactly("パスワードが長すぎます（全角文字は1文字を3バイトとして、72バイトまで）");
  }

  @Test
  void 入れていなければ短すぎると同じ文言() {
    assertThat(messages(null)).containsExactly("パスワードは8文字以上で入力してください");
  }
}
