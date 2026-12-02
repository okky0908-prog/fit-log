package com.okimoto.fitlog.auth.controller;

import jakarta.validation.constraints.NotBlank;

/**
 * A-08 パスワードのリセットの申請のリクエスト。ログイン（A-02）と同じく、形の決まりは確かめない（形の違うアドレスは、登録されていないアドレスと同じ扱い）
 *
 * @param email 登録したメールアドレス（前後の空白と大文字・小文字の違いは問わない）
 */
public record PasswordResetRequest(@NotBlank(message = "メールアドレスを入力してください") String email) {}
