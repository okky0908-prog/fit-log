package com.okimoto.fitlog.stats;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.okimoto.fitlog.support.SqlCounter;
import com.okimoto.fitlog.support.TestAccounts;
import com.okimoto.fitlog.support.TestAccounts.Account;
import com.okimoto.fitlog.support.TestcontainersConfiguration;
import com.okimoto.fitlog.support.WorkoutFixture;
import com.okimoto.fitlog.workout.repository.WorkoutRepository;
import java.time.LocalDate;
import org.jooq.DSLContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.ObjectMapper;

/**
 * 消費カロリー（F-86）を、記録・体重・種目の METs・ランニングの速さの METs（running_mets）の入った DB で確かめる。計算の分岐は
 * CalorieRulesTest、ここでは SQL でまとめる値（体重の選び方・有酸素の METs・筋トレの重みづけ）と、本人だけに出すこと（docs/test-plan.md
 * 4.2）を確かめる。体重はどれも 70kg（違う値を使うときは書く）
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class CalorieIntegrationTest {

  @Autowired private MockMvc mockMvc;
  @Autowired private ObjectMapper objectMapper;
  @Autowired private DSLContext dsl;
  @Autowired private WorkoutRepository workoutRepository;
  @Autowired private SqlCounter sqlCounter;

  private TestAccounts accounts;
  private WorkoutFixture workouts;

  @BeforeEach
  void setUp() {
    accounts = new TestAccounts(mockMvc, objectMapper, dsl);
    workouts = new WorkoutFixture(dsl, workoutRepository);
  }

  @Nested
  class 記録ごと_A24 {

    /** 体重は「実施日以前で一番近い日」：当日・前日は使い、翌日は使わない（docs/test-plan.md 5.5） */
    @Test
    void 体重は実施日以前で一番近い日を使い_翌日の記録は使わない() throws Exception {
      Account me = accounts.signup();
      long workout =
          workouts
              .of(me.id())
              .performedOn(day("2026-11-10"))
              .durationMin(60)
              .weightReps("ベンチプレス", 60, 10, 3)
              .save();

      bodyRecord(me, "2026-11-11", 70.0);
      calories(me, workout)
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.status").value("no_body_record"))
          .andExpect(jsonPath("$.totalKcal").isEmpty())
          .andExpect(jsonPath("$.aerobicKcal").isEmpty())
          .andExpect(jsonPath("$.strengthKcal").isEmpty())
          .andExpect(jsonPath("$.bodyWeightRecordedOn").isEmpty());

      // 前日の 70kg：6.0 × 70 × 1時間 × 1.05 ＝ 441
      bodyRecord(me, "2026-11-09", 70.0);
      calories(me, workout)
          .andExpect(jsonPath("$.status").value("ok"))
          .andExpect(jsonPath("$.totalKcal").value(441))
          .andExpect(jsonPath("$.strengthKcal").value(441))
          .andExpect(jsonPath("$.aerobicKcal").value(0))
          .andExpect(jsonPath("$.strengthIncluded").value(true))
          .andExpect(jsonPath("$.bodyWeightRecordedOn").value("2026-11-09"));

      // 当日の 80kg があれば、そちら：6.0 × 80 × 1.05 ＝ 504。体重の値そのものは返さない
      bodyRecord(me, "2026-11-10", 80.0);
      calories(me, workout)
          .andExpect(jsonPath("$.totalKcal").value(504))
          .andExpect(jsonPath("$.bodyWeightRecordedOn").value("2026-11-10"))
          .andExpect(jsonPath("$.bodyWeightKg").doesNotExist());
    }

    /** ランニングで距離があるセットは、速さの METs（区切りちょうどは、その区切りの値）。距離がなければ種目の METs */
    @Test
    void ランニングは速さのMETsを使い_区切りちょうどはその値_距離がなければ種目のMETs() throws Exception {
      Account me = accounts.signup();
      bodyRecord(me, "2026-11-01", 70.0);

      // 8.0km/時ちょうど → 8.3：8.3 × 70 × 1.05 ＝ 610.05 → 610
      assertAerobic(me, run(me, "ランニング", 3600, 8.0), 610);
      // 7.99km/時 → 6.0：6.0 × 70 × 1.05 ＝ 441
      assertAerobic(me, run(me, "ランニング", 3600, 7.99), 441);
      // 22.5km/時ちょうど → 23.0：23.0 × 70 × 1.05 ＝ 1690.5 → 1691
      assertAerobic(me, run(me, "トレッドミル", 3600, 22.5), 1691);
      // 距離なし → ジョギングの種目の METs 7.0：7.0 × 70 × 0.5時間 × 1.05 ＝ 257.25 → 257
      assertAerobic(me, run(me, "ジョギング", 1800, null), 257);
      // ランニングでない種目は、距離があっても種目の METs（サイクリング 7.5）：7.5 × 70 × 1.05 ＝ 551.25 → 551
      assertAerobic(me, run(me, "サイクリング", 3600, 20.0), 551);
    }

    /** docs/test-plan.md 5.5 のケース 6。筋トレの METs はセット数で重みづけた平均（6.0 × 3セット・3.5 × 1セット → 5.375） */
    @Test
    void 有酸素と筋トレ_筋トレのMETsはセット数で重みづけ_時間はトレーニング時間から有酸素を引く() throws Exception {
      Account me = accounts.signup();
      bodyRecord(me, "2026-11-01", 70.0);
      long workout =
          workouts
              .of(me.id())
              .performedOn(day("2026-11-10"))
              .durationMin(90)
              .weightReps("ベンチプレス", 60, 10, 3)
              .weightReps("ダンベルプレス", 20, 10, 1)
              .timeDistance("ランニング", 3600, 8.0)
              .save();

      // 有酸素 610.05、筋トレ 5.375 × 70 × 0.5時間 × 1.05 ＝ 197.53… → 198、合計 807.58… → 808
      calories(me, workout)
          .andExpect(jsonPath("$.totalKcal").value(808))
          .andExpect(jsonPath("$.aerobicKcal").value(610))
          .andExpect(jsonPath("$.strengthKcal").value(198))
          .andExpect(jsonPath("$.strengthIncluded").value(true));
    }

    @Test
    void トレーニング時間がなければ_有酸素だけで_筋トレは含まない() throws Exception {
      Account me = accounts.signup();
      bodyRecord(me, "2026-11-01", 70.0);
      long workout =
          workouts
              .of(me.id())
              .performedOn(day("2026-11-10"))
              .weightReps("ベンチプレス", 60, 10, 3)
              .timeDistance("ランニング", 3600, 8.0)
              .save();

      calories(me, workout)
          .andExpect(jsonPath("$.totalKcal").value(610))
          .andExpect(jsonPath("$.strengthKcal").value(0))
          .andExpect(jsonPath("$.strengthIncluded").value(false));
    }

    /** docs/test-plan.md 4.2。他人の記録は、見てよい公開の記録でも 404（消費カロリーがあることも知らせない） */
    @Test
    void 他人の記録は公開でも404_ない記録も404_ログインしていなければ401() throws Exception {
      Account me = accounts.signup();
      Account other = accounts.signup();
      bodyRecord(other, "2026-11-01", 70.0);
      long othersWorkout =
          workouts.of(other.id()).performedOn(day("2026-11-10")).visibility("public").save();

      calories(me, othersWorkout)
          .andExpect(status().isNotFound())
          .andExpect(jsonPath("$.code").value("WORKOUT_NOT_FOUND"));
      calories(me, 999_999_999L).andExpect(status().isNotFound());
      mockMvc
          .perform(get("/api/workouts/" + othersWorkout + "/calories"))
          .andExpect(status().isUnauthorized());
      // 本人なら見られる
      calories(other, othersWorkout).andExpect(status().isOk());
    }

    private long run(Account account, String exercise, int durationSec, Double distanceKm) {
      return workouts
          .of(account.id())
          .performedOn(day("2026-11-10"))
          .timeDistance(exercise, durationSec, distanceKm)
          .save();
    }

    private void assertAerobic(Account account, long workout, int kcal) throws Exception {
      calories(account, workout)
          .andExpect(jsonPath("$.aerobicKcal").value(kcal))
          .andExpect(jsonPath("$.totalKcal").value(kcal));
    }
  }

  @Nested
  class 週間と月間の合計_A90_A91 {

    /** 計算できなかった記録（体重の記録がない日の記録）を除いて足し、除いた数を返す。他人の記録は入らない */
    @Test
    void 計算できた記録だけを足し_除いた数を返す_前の期間に記録がなければnull() throws Exception {
      Account me = accounts.signup();
      Account other = accounts.signup();
      // 11/2 の記録は、体重の記録（11/5 から）がないので除く
      workouts
          .of(me.id())
          .performedOn(day("2026-11-02"))
          .durationMin(60)
          .weightReps("ベンチプレス", 60, 10, 3)
          .save();
      bodyRecord(me, "2026-11-05", 70.0);
      // 441 ＋ 610 ＝ 1051（11/9〜11/15 の週）
      workouts
          .of(me.id())
          .performedOn(day("2026-11-10"))
          .durationMin(60)
          .weightReps("ベンチプレス", 60, 10, 3)
          .save();
      workouts.of(me.id()).performedOn(day("2026-11-12")).timeDistance("ランニング", 3600, 8.0).save();
      bodyRecord(other, "2026-11-01", 70.0);
      workouts
          .of(other.id())
          .performedOn(day("2026-11-10"))
          .durationMin(60)
          .weightReps("ベンチプレス", 60, 10, 3)
          .save();

      weekly(me, "2026-11-10")
          .andExpect(jsonPath("$.summary.caloriesKcal").value(1051))
          .andExpect(jsonPath("$.summary.caloriesExcludedWorkoutCount").value(0))
          // 前の週（11/2〜11/8）は、11/2 の記録しかなく、計算できない
          .andExpect(jsonPath("$.previous.caloriesKcal").isEmpty())
          .andExpect(jsonPath("$.previous.caloriesExcludedWorkoutCount").value(1));
      monthly(me, "2026-11")
          .andExpect(jsonPath("$.summary.caloriesKcal").value(1051))
          .andExpect(jsonPath("$.summary.caloriesExcludedWorkoutCount").value(1))
          .andExpect(jsonPath("$.previous.caloriesKcal").isEmpty())
          .andExpect(jsonPath("$.previous.caloriesExcludedWorkoutCount").value(0));
    }

    /** docs/test-plan.md 4.7。消費カロリーを足しても、記録の数によらず SQL の数が同じ */
    @Test
    void 記録の数によらずSQLの数が同じ() throws Exception {
      Account me = accounts.signup();
      bodyRecord(me, "2026-11-01", 70.0);
      workouts
          .of(me.id())
          .performedOn(day("2026-11-10"))
          .durationMin(60)
          .weightReps("ベンチプレス", 60, 10, 3)
          .save();
      int one = sqlCounter.count(() -> weekly(me, "2026-11-10").andExpect(status().isOk()));

      for (int i = 0; i < 5; i++) {
        workouts
            .of(me.id())
            .performedOn(day("2026-11-1" + (i % 5 + 1)))
            .durationMin(60)
            .weightReps("スクワット", 100, 5, 3)
            .timeDistance("ランニング", 1800, 5.0)
            .save();
      }

      assertThat(one).isPositive();
      assertThat(sqlCounter.count(() -> weekly(me, "2026-11-10").andExpect(status().isOk())))
          .isEqualTo(one);
    }
  }

  private static LocalDate day(String value) {
    return LocalDate.parse(value);
  }

  private void bodyRecord(Account account, String date, double weightKg) throws Exception {
    mockMvc
        .perform(
            put("/api/body-records/" + date)
                .header(HttpHeaders.AUTHORIZATION, account.bearer())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"weight\": " + weightKg + ", \"weightUnit\": \"kg\"}"))
        .andExpect(status().is2xxSuccessful());
  }

  private ResultActions calories(Account account, long workoutId) throws Exception {
    return mockMvc.perform(
        get("/api/workouts/" + workoutId + "/calories")
            .header(HttpHeaders.AUTHORIZATION, account.bearer()));
  }

  private ResultActions weekly(Account account, String date) throws Exception {
    return mockMvc.perform(
        get("/api/stats/weekly?date=" + date).header(HttpHeaders.AUTHORIZATION, account.bearer()));
  }

  private ResultActions monthly(Account account, String month) throws Exception {
    return mockMvc.perform(
        get("/api/stats/monthly?month=" + month)
            .header(HttpHeaders.AUTHORIZATION, account.bearer()));
  }
}
