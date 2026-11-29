package com.okimoto.fitlog.user.repository;

import static com.okimoto.fitlog.jooq.Tables.FOLLOWS;
import static com.okimoto.fitlog.jooq.Tables.USERS;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.inline;
import static org.jooq.impl.DSL.lower;
import static org.jooq.impl.DSL.noCondition;
import static org.jooq.impl.DSL.row;
import static org.jooq.impl.DSL.when;

import com.okimoto.fitlog.common.calc.Cursor;
import com.okimoto.fitlog.follow.repository.FollowUserRow;
import com.okimoto.fitlog.jooq.tables.Follows;
import com.okimoto.fitlog.user.calc.UserSearchRules;
import java.util.List;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Records;
import org.jooq.SelectOnConditionStep;
import org.jooq.SortField;
import org.springframework.stereotype.Repository;

/**
 * ユーザー検索（A-83）。行の形はフォロー一覧（A-72）と同じ（見ている人から見たフォローの状態・自分かを付ける）。
 *
 * <p>部分一致は {@code LOWER(列) LIKE} で探す（pg_bigm の索引 {@code LOWER(username)}・{@code
 * LOWER(display_name)} が効く）
 */
@Repository
public class UserSearchRepository {

  /** 見ている人から、一覧の各人へのフォロー */
  private static final Follows MINE = FOLLOWS.as("mine");

  private final DSLContext dsl;

  public UserSearchRepository(DSLContext dsl) {
    this.dsl = dsl;
  }

  /**
   * キーワードで探す。ユーザー名・表示名の部分一致。並びは一致の度合い（{@link UserSearchRules#rank}）、同じならユーザー名（小文字）の順。
   *
   * @param keyword 小文字にそろえた語（空でない）
   * @param after この位置より後から返す。最初のページは null
   */
  public List<FollowUserRow> search(
      long me, String keyword, Cursor.RankedPosition after, int limit) {
    String escaped = UserSearchRules.escapeLike(keyword);
    Field<String> name = lower(USERS.USERNAME);
    Field<Integer> rank =
        when(name.like(escaped + "%", UserSearchRules.LIKE_ESCAPE), inline(0)).otherwise(inline(1));
    String contains = "%" + escaped + "%";
    Condition matches =
        name.like(contains, UserSearchRules.LIKE_ESCAPE)
            .or(lower(USERS.DISPLAY_NAME).like(contains, UserSearchRules.LIKE_ESCAPE));
    Condition afterCursor =
        after == null ? noCondition() : row(rank, name).gt(after.rank(), after.name());
    return select(me)
        .where(matches)
        .and(afterCursor)
        .orderBy(rank.asc(), name.asc())
        .limit(limit)
        .fetch(Records.mapping(FollowUserRow::new));
  }

  /**
   * 最近参加したユーザー（キーワードが空のとき）。登録日時の新しい順（同じなら ID の大きい順）。
   *
   * @param after この位置より後から返す。最初のページは null
   */
  public List<FollowUserRow> newest(long me, Cursor.Position after, int limit) {
    Condition afterCursor =
        after == null
            ? noCondition()
            : row(USERS.CREATED_AT, USERS.ID).lt(after.createdAt(), after.id());
    List<SortField<?>> order = List.of(USERS.CREATED_AT.desc(), USERS.ID.desc());
    return select(me)
        .where(afterCursor)
        .orderBy(order)
        .limit(limit)
        .fetch(Records.mapping(FollowUserRow::new));
  }

  private SelectOnConditionStep<
          org.jooq.Record9<
              Long,
              java.time.OffsetDateTime,
              String,
              String,
              Boolean,
              String,
              String,
              String,
              Boolean>>
      select(long me) {
    return dsl.select(
            USERS.ID,
            USERS.CREATED_AT,
            USERS.USERNAME,
            USERS.DISPLAY_NAME,
            USERS.IS_PRIVATE,
            USERS.ICON_KEY,
            USERS.BIO,
            MINE.STATUS,
            field(USERS.ID.eq(me)))
        .from(USERS)
        .leftJoin(MINE)
        .on(MINE.FOLLOWER_ID.eq(me).and(MINE.FOLLOWEE_ID.eq(USERS.ID)));
  }
}
