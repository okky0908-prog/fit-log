package com.okimoto.fitlog.follow.repository;

import java.time.OffsetDateTime;

/**
 * フォロー中・フォロワー・リクエスト一覧の1人（A-72〜A-74 の元のデータ）。
 *
 * @param id フォローの行（カーソルに使う）
 * @param sortedAt 並び順とカーソルに使う日時（フォロー一覧は承認された日時、リクエスト一覧はリクエストした日時）
 * @param username ユーザー名
 * @param displayName 表示名
 * @param isPrivate 鍵アカウントか
 * @param iconKey アイコンの S3 のキー。なければ null
 * @param bio 自己紹介
 * @param myStatus 見ている人からこの人へのフォローの状態（pending・accepted）。なければ null
 * @param me 見ている人自身か
 */
public record FollowUserRow(
    long id,
    OffsetDateTime sortedAt,
    String username,
    String displayName,
    boolean isPrivate,
    String iconKey,
    String bio,
    String myStatus,
    boolean me) {}
