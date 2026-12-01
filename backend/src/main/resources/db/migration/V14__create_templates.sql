-- テンプレート（docs/database.md「workout_templates・template_exercises・template_sets」）。記録と同じ「種目 → セット」の形を持つ
CREATE TABLE workout_templates (
  id         BIGINT      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  user_id    BIGINT      NOT NULL REFERENCES users (id) ON DELETE CASCADE,
  name       VARCHAR(30) NOT NULL CHECK (LENGTH(name) >= 1),
  created_at TIMESTAMPTZ NOT NULL,
  updated_at TIMESTAMPTZ NOT NULL
);

-- 一覧（A-40。更新日時の新しい順）と、20件の上限を数えるとき
CREATE INDEX ix_workout_templates_user ON workout_templates (user_id, updated_at DESC, id DESC);

CREATE TABLE template_exercises (
  id          BIGINT   GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  template_id BIGINT   NOT NULL REFERENCES workout_templates (id) ON DELETE CASCADE,
  -- CASCADE：自分専用の種目を消したら、テンプレートからも外す（記録で使っている種目は消せないが、テンプレートだけなら消せる）
  exercise_id BIGINT   NOT NULL REFERENCES exercises (id) ON DELETE CASCADE,
  -- 種目が外れると飛びができる（1, 3）。並び順として使うだけなので、そのままにする
  sort_order  SMALLINT NOT NULL CHECK (sort_order BETWEEN 1 AND 20),
  UNIQUE (template_id, sort_order)
);

CREATE INDEX ix_template_exercises_exercise ON template_exercises (exercise_id);

-- workout_sets と同じ列・制約
CREATE TABLE template_sets (
  id                   BIGINT       GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  template_exercise_id BIGINT       NOT NULL REFERENCES template_exercises (id) ON DELETE CASCADE,
  sort_order           SMALLINT     NOT NULL CHECK (sort_order BETWEEN 1 AND 20),
  weight_kg            NUMERIC(6,3) CHECK (weight_kg BETWEEN 0.226 AND 500),
  reps                 INTEGER      CHECK (reps BETWEEN 0 AND 9999),
  duration_sec         INTEGER      CHECK (duration_sec BETWEEN 1 AND 86400),
  distance_km          NUMERIC(6,3) CHECK (distance_km BETWEEN 0.01 AND 500),
  UNIQUE (template_exercise_id, sort_order),
  CHECK (
       (weight_kg IS NOT NULL AND reps IS NOT NULL AND duration_sec IS NULL AND distance_km IS NULL)
    OR (weight_kg IS NULL AND reps IS NOT NULL AND duration_sec IS NULL AND distance_km IS NULL)
    OR (weight_kg IS NULL AND reps IS NULL AND duration_sec IS NOT NULL)
  )
);
