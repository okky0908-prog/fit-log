-- 一覧の「自己ベスト更新」の印（PersonalBestRepository）を速くするため、記録の種目の行に、
-- 記録の持ち主・実施日・投稿日時の写しと、その種目の最大重量（回数が1回以上のセット）を持つ（#242。docs/database.md「workout_exercises」）。
--
-- これまでは、表示する「記録 × 種目」の組ごとに、その人のそれより前の記録をすべてたどって最大重量を求めていた
-- （パフォーマンステストで DB の時間の約8割。docs/performance-test-results.md 1.2）。
-- 写しと索引 (user_id, exercise_id, performed_on, created_at, workout_id) があれば、組ごとに索引を少し読むだけで求まる。
--
-- 写しは記録の行と複合の外部キーでつなぎ、ON UPDATE CASCADE にする。記録の実施日を変えたら、DB が写しも変える
-- （アプリは編集で種目の行を入れ直すので、どちらでもそろうが、アプリの処理に漏れがあっても値がずれないようにする）。
-- 最大重量は、アプリが種目とセットを入れるときに入れる（WorkoutRepository）。
--
-- マイグレーションの種類（docs/database.md「本番に載せたあとのマイグレーションの確かめ方」）：すでにある行を書き換える・決まりを足す。
-- 値を入れてから NOT NULL と外部キーを足すので、合わない行は残らない。

-- 複合の外部キーの参照先（id だけで一意なので、この組も必ず一意）
ALTER TABLE workouts
  ADD CONSTRAINT uq_workouts_personal_best_key UNIQUE (id, user_id, performed_on, created_at);

ALTER TABLE workout_exercises
  ADD COLUMN user_id       BIGINT,
  ADD COLUMN performed_on  DATE,
  ADD COLUMN created_at    TIMESTAMPTZ,
  -- その種目の、回数が1回以上のセットの最大重量（kg）。重量のある回数1回以上のセットがなければ NULL
  ADD COLUMN max_weight_kg NUMERIC(6,3) CHECK (max_weight_kg BETWEEN 0.226 AND 500);

-- すでにある行に値を入れる
UPDATE workout_exercises AS we
   SET user_id = w.user_id,
       performed_on = w.performed_on,
       created_at = w.created_at,
       max_weight_kg = (SELECT max(s.weight_kg)
                          FROM workout_sets AS s
                         WHERE s.workout_exercise_id = we.id
                           AND s.weight_kg IS NOT NULL
                           AND s.reps >= 1)
  FROM workouts AS w
 WHERE w.id = we.workout_id;

ALTER TABLE workout_exercises
  ALTER COLUMN user_id SET NOT NULL,
  ALTER COLUMN performed_on SET NOT NULL,
  ALTER COLUMN created_at SET NOT NULL,
  ADD CONSTRAINT fk_workout_exercises_workout_key
    FOREIGN KEY (workout_id, user_id, performed_on, created_at)
    REFERENCES workouts (id, user_id, performed_on, created_at)
    ON UPDATE CASCADE ON DELETE CASCADE;

-- 同じ人・同じ種目の、それより前の記録の最大重量を、索引だけで求める（重量のない種目の行は入れない）
CREATE INDEX ix_workout_exercises_personal_best
  ON workout_exercises (user_id, exercise_id, performed_on, created_at, workout_id)
  INCLUDE (max_weight_kg)
  WHERE max_weight_kg IS NOT NULL;
