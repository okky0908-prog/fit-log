package com.okimoto.fitlog.goal.repository;

import static com.okimoto.fitlog.jooq.Tables.FOLLOWS;
import static com.okimoto.fitlog.jooq.Tables.GOALS;
import static com.okimoto.fitlog.jooq.Tables.USERS;
import static org.jooq.impl.DSL.exists;
import static org.jooq.impl.DSL.selectOne;

import org.jooq.Condition;

/**
 * 「ログイン中のユーザーが、その目標を見てよいか」の条件（docs/features.md「目標」の閲覧の制御。投稿と同じ規則。docs/database.md「閲覧の制御の条件」）。
 * 公開した目標・応援を読むすべての SQL で、この条件を使う。体重の目標は DB の CHECK で自分のみにしかできない
 *
 * <p>使う SQL は、goals と、持ち主の users（{@code users.id = goals.user_id}）を結合しておく
 */
public final class GoalVisibility {

  private GoalVisibility() {}

  public static Condition visibleTo(long me) {
    return GOALS
        .USER_ID
        .eq(me) // 本人はすべて見られる
        .or(
            GOALS
                .VISIBILITY
                .ne("private") // 自分のみの目標は、本人以外は見られない
                .and(
                    // 鍵アカウントでない人の公開の目標は、全員が見られる
                    GOALS
                        .VISIBILITY
                        .eq("public")
                        .and(USERS.IS_PRIVATE.isFalse())
                        // それ以外（フォロワー限定・鍵アカウントの公開）は、承認済みのフォロワーだけ
                        .or(isAcceptedFollower(me))));
  }

  /** me が、持ち主の承認済みのフォロワーか（リクエスト中は含めない。向きを取り違えない：me がフォローする側） */
  private static Condition isAcceptedFollower(long me) {
    return exists(
        selectOne()
            .from(FOLLOWS)
            .where(FOLLOWS.FOLLOWER_ID.eq(me))
            .and(FOLLOWS.FOLLOWEE_ID.eq(GOALS.USER_ID))
            .and(FOLLOWS.STATUS.eq("accepted")));
  }
}
