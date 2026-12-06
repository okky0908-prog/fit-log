package com.okimoto.fitlog.common.controller;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 新しいパスワードの入力の決まり（8〜72文字・72バイトまで。docs/api.md A-01）。新規登録・パスワードの再設定・変更で同じ。
 *
 * <p>下限・上限・バイト数で文言を分けるので、決まりを1つずつ重ねる（どれかに違反すると、その文言が入る）。BCrypt が扱えるのは72バイトまで（日本語は1文字3バイト）。
 * 入れていないときは、短すぎるときと同じ文言にする
 */
@NotNull(message = Password.MIN_MESSAGE)
@Size(min = Password.MIN, message = Password.MIN_MESSAGE)
@Size(max = Password.MAX, message = Password.MAX_MESSAGE)
@MaxBytes(value = Password.MAX, message = Password.BYTES_MESSAGE)
@Target({ElementType.FIELD, ElementType.RECORD_COMPONENT, ElementType.PARAMETER})
@Retention(RetentionPolicy.RUNTIME)
@Constraint(validatedBy = {})
public @interface Password {

  int MIN = 8;
  int MAX = 72;
  String MIN_MESSAGE = "パスワードは8文字以上で入力してください";
  String MAX_MESSAGE = "パスワードは72文字以内で入力してください";
  String BYTES_MESSAGE = "パスワードが長すぎます（全角文字は1文字を3バイトとして、72バイトまで）";

  /** 使わない（違反の文言は、重ねた決まりのものが入る） */
  String message() default "";

  Class<?>[] groups() default {};

  Class<? extends Payload>[] payload() default {};
}
