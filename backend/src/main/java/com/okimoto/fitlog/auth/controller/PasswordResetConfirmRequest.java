package com.okimoto.fitlog.auth.controller;

import com.okimoto.fitlog.common.controller.Password;

/**
 * A-09 パスワードの再設定のリクエスト。新しいパスワードの決まりは新規登録（A-01）と同じ。
 *
 * <p>新しいパスワードが決まりに合わないときは、トークンを確かめる前に 400（VALIDATION_FAILED）にするので、トークンは使用済みにならない
 *
 * @param token メールのリンクの {@code ?token=} の値
 * @param newPassword 新しいパスワード（8〜72文字・72バイトまで）
 */
public record PasswordResetConfirmRequest(String token, @Password String newPassword) {}
