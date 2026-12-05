package com.okimoto.fitlog.auth.controller;

import com.okimoto.fitlog.common.controller.MaxBytes;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * A-09 パスワードの再設定のリクエスト。新しいパスワードの決まりは新規登録（A-01）と同じ。
 *
 * <p>新しいパスワードが決まりに合わないときは、トークンを確かめる前に 400（VALIDATION_FAILED）にするので、トークンは使用済みにならない
 *
 * @param token メールのリンクの {@code ?token=} の値
 * @param newPassword 新しいパスワード（8〜72文字・72バイトまで）
 */
public record PasswordResetConfirmRequest(
    String token,
    // @Size を2つ重ねると、仕様書には片方しか載らないので補う
    @Schema(minLength = 8, maxLength = 72)
        @NotNull(message = SignupRequest.PASSWORD_MIN_MESSAGE)
        @Size(min = 8, message = SignupRequest.PASSWORD_MIN_MESSAGE)
        @Size(max = 72, message = "パスワードは72文字以内で入力してください")
        @MaxBytes(value = 72, message = "パスワードが長すぎます（全角文字は1文字を3バイトとして、72バイトまで）")
        String newPassword) {}
