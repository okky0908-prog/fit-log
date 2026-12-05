package com.okimoto.fitlog.logging.controller;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * 画面で起きたエラーの報告（A-130）。ログを大きくしすぎないよう、それぞれ長さの上限を決める（画面側で上限まで切ってから送る）。
 *
 * <p>長さは、画面が JavaScript の {@code slice} で切るのに合わせて、UTF-16 の数（{@code @Size}）で数える
 *
 * @param kind どこで拾ったか。render：画面の表示中（React）、error：捕まえ損ねた例外、unhandledrejection：捕まえ損ねた Promise の失敗
 * @param message エラーの文言
 * @param stack スタックトレース（ないこともある）
 * @param path エラーが起きた画面のパス（URL の検索条件は含めない）
 */
public record ClientErrorReport(
    @NotNull(message = "エラーの種類を指定してください")
        @Pattern(regexp = "render|error|unhandledrejection", message = "エラーの種類が正しくありません")
        String kind,
    @NotBlank(message = "エラーの文言を指定してください") @Size(max = MESSAGE_MAX, message = "エラーの文言は1000文字までです")
        String message,
    @Size(max = STACK_MAX, message = "スタックトレースは8000文字までです") String stack,
    @NotNull(message = "画面のパスを指定してください")
        @Pattern(regexp = "/.*", message = "画面のパスは / で始めてください")
        @Size(max = PATH_MAX, message = "画面のパスは200文字までです")
        String path) {

  public static final int MESSAGE_MAX = 1000;
  public static final int STACK_MAX = 8000;
  public static final int PATH_MAX = 200;
}
