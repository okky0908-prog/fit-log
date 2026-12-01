package com.okimoto.fitlog.template.repository;

import static com.okimoto.fitlog.jooq.Tables.EXERCISES;
import static com.okimoto.fitlog.jooq.Tables.TEMPLATE_EXERCISES;
import static com.okimoto.fitlog.jooq.Tables.TEMPLATE_SETS;
import static com.okimoto.fitlog.jooq.Tables.WORKOUT_TEMPLATES;
import static org.jooq.impl.DSL.multiset;
import static org.jooq.impl.DSL.select;

import com.okimoto.fitlog.workout.calc.StoredSet;
import com.okimoto.fitlog.workout.repository.NewWorkout;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import org.jooq.DSLContext;
import org.jooq.Records;
import org.springframework.stereotype.Repository;

/** テンプレート（workout_templates・template_exercises・template_sets）の読み書き（docs/database.md） */
@Repository
public class TemplateRepository {

  private final DSLContext dsl;

  public TemplateRepository(DSLContext dsl) {
    this.dsl = dsl;
  }

  /**
   * テンプレートを作る。
   *
   * @param exercises 保存する値（kg・km）にした種目とセット
   * @return 作ったテンプレートの ID
   */
  public long insert(
      long userId, String name, List<NewWorkout.Exercise> exercises, OffsetDateTime now) {
    long id =
        dsl.insertInto(WORKOUT_TEMPLATES)
            .set(WORKOUT_TEMPLATES.USER_ID, userId)
            .set(WORKOUT_TEMPLATES.NAME, name)
            .set(WORKOUT_TEMPLATES.CREATED_AT, now)
            .set(WORKOUT_TEMPLATES.UPDATED_AT, now)
            .returning(WORKOUT_TEMPLATES.ID)
            .fetchSingle()
            .getId();
    insertExercises(id, exercises);
    return id;
  }

  /**
   * 本人のテンプレートの名前・種目・セットを置き換え、更新日時を入れる。
   *
   * @return 置き換えたか（他人のテンプレート・ないテンプレートなら false）
   */
  public boolean update(
      long id, long userId, String name, List<NewWorkout.Exercise> exercises, OffsetDateTime now) {
    boolean updated =
        dsl.update(WORKOUT_TEMPLATES)
                .set(WORKOUT_TEMPLATES.NAME, name)
                .set(WORKOUT_TEMPLATES.UPDATED_AT, now)
                .where(WORKOUT_TEMPLATES.ID.eq(id))
                .and(WORKOUT_TEMPLATES.USER_ID.eq(userId))
                .execute()
            > 0;
    if (updated) {
      // セットは外部キーの CASCADE で一緒に消える
      dsl.deleteFrom(TEMPLATE_EXERCISES).where(TEMPLATE_EXERCISES.TEMPLATE_ID.eq(id)).execute();
      insertExercises(id, exercises);
    }
    return updated;
  }

  /** 本人のテンプレートを消す。種目・セットは CASCADE で消える。消したら true */
  public boolean delete(long id, long userId) {
    return dsl.deleteFrom(WORKOUT_TEMPLATES)
            .where(WORKOUT_TEMPLATES.ID.eq(id))
            .and(WORKOUT_TEMPLATES.USER_ID.eq(userId))
            .execute()
        > 0;
  }

  /** 本人のテンプレートの数（20件の上限。数える前に users の行をロックしておく） */
  public int count(long userId) {
    return dsl.fetchCount(WORKOUT_TEMPLATES, WORKOUT_TEMPLATES.USER_ID.eq(userId));
  }

  /** 本人のテンプレート1件（種目とセットを含む）。他人のテンプレート・ないテンプレートなら空 */
  public Optional<TemplateDetail> findOwn(long id, long userId) {
    return dsl.select(
            WORKOUT_TEMPLATES.ID,
            WORKOUT_TEMPLATES.NAME,
            WORKOUT_TEMPLATES.CREATED_AT,
            WORKOUT_TEMPLATES.UPDATED_AT,
            multiset(
                    select(
                            TEMPLATE_EXERCISES.EXERCISE_ID,
                            EXERCISES.NAME,
                            EXERCISES.BODY_PART,
                            EXERCISES.RECORD_TYPE,
                            EXERCISES.IS_RUNNING,
                            multiset(
                                    select(
                                            TEMPLATE_SETS.WEIGHT_KG,
                                            TEMPLATE_SETS.REPS,
                                            TEMPLATE_SETS.DURATION_SEC,
                                            TEMPLATE_SETS.DISTANCE_KM)
                                        .from(TEMPLATE_SETS)
                                        .where(
                                            TEMPLATE_SETS.TEMPLATE_EXERCISE_ID.eq(
                                                TEMPLATE_EXERCISES.ID))
                                        .orderBy(TEMPLATE_SETS.SORT_ORDER))
                                .convertFrom(r -> r.map(Records.mapping(StoredSet::new))))
                        .from(TEMPLATE_EXERCISES)
                        .join(EXERCISES)
                        .on(EXERCISES.ID.eq(TEMPLATE_EXERCISES.EXERCISE_ID))
                        .where(TEMPLATE_EXERCISES.TEMPLATE_ID.eq(WORKOUT_TEMPLATES.ID))
                        .orderBy(TEMPLATE_EXERCISES.SORT_ORDER))
                .convertFrom(r -> r.map(Records.mapping(TemplateDetail.Exercise::new))))
        .from(WORKOUT_TEMPLATES)
        .where(WORKOUT_TEMPLATES.ID.eq(id))
        .and(WORKOUT_TEMPLATES.USER_ID.eq(userId))
        .fetchOptional(Records.mapping(TemplateDetail::new));
  }

  /** 本人のテンプレートをすべて、更新日時の新しい順に（A-40）。種目の名前は1回の SQL でまとめて取る */
  public List<TemplateSummary> findAllOwn(long userId) {
    return dsl.select(
            WORKOUT_TEMPLATES.ID,
            WORKOUT_TEMPLATES.NAME,
            WORKOUT_TEMPLATES.UPDATED_AT,
            multiset(
                    select(EXERCISES.NAME)
                        .from(TEMPLATE_EXERCISES)
                        .join(EXERCISES)
                        .on(EXERCISES.ID.eq(TEMPLATE_EXERCISES.EXERCISE_ID))
                        .where(TEMPLATE_EXERCISES.TEMPLATE_ID.eq(WORKOUT_TEMPLATES.ID))
                        .orderBy(TEMPLATE_EXERCISES.SORT_ORDER))
                .convertFrom(r -> r.map(org.jooq.Record1::value1)))
        .from(WORKOUT_TEMPLATES)
        .where(WORKOUT_TEMPLATES.USER_ID.eq(userId))
        .orderBy(WORKOUT_TEMPLATES.UPDATED_AT.desc(), WORKOUT_TEMPLATES.ID.desc())
        .fetch(Records.mapping(TemplateSummary::new));
  }

  private void insertExercises(long templateId, List<NewWorkout.Exercise> exercises) {
    for (int i = 0; i < exercises.size(); i++) {
      NewWorkout.Exercise exercise = exercises.get(i);
      long templateExerciseId =
          dsl.insertInto(TEMPLATE_EXERCISES)
              .set(TEMPLATE_EXERCISES.TEMPLATE_ID, templateId)
              .set(TEMPLATE_EXERCISES.EXERCISE_ID, exercise.exerciseId())
              .set(TEMPLATE_EXERCISES.SORT_ORDER, (short) (i + 1))
              .returning(TEMPLATE_EXERCISES.ID)
              .fetchSingle()
              .getId();
      var sets =
          dsl.insertInto(
              TEMPLATE_SETS,
              TEMPLATE_SETS.TEMPLATE_EXERCISE_ID,
              TEMPLATE_SETS.SORT_ORDER,
              TEMPLATE_SETS.WEIGHT_KG,
              TEMPLATE_SETS.REPS,
              TEMPLATE_SETS.DURATION_SEC,
              TEMPLATE_SETS.DISTANCE_KM);
      List<StoredSet> exerciseSets = exercise.sets();
      for (int j = 0; j < exerciseSets.size(); j++) {
        StoredSet set = exerciseSets.get(j);
        sets =
            sets.values(
                templateExerciseId,
                (short) (j + 1),
                set.weightKg(),
                set.reps(),
                set.durationSec(),
                set.distanceKm());
      }
      sets.execute();
    }
  }
}
