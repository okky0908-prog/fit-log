-- 目標（docs/database.md「goals」「goal_achievements」「goal_cheers」）。
-- 目標値の刻み（0.25kg・0.5lb など）は入力した単位で決まるので、CHECK では範囲だけを止め、刻みはアプリで確かめる
CREATE TABLE goals (
  id           BIGINT        GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  user_id      BIGINT        NOT NULL REFERENCES users (id) ON DELETE CASCADE,
  -- 種類（頻度・量・重量・体重）。あとから変えられない（F-101）
  goal_type    VARCHAR(20)   NOT NULL CHECK (goal_type IN ('frequency', 'volume', 'weight', 'body_weight')),
  name         VARCHAR(30)   NOT NULL CHECK (LENGTH(name) >= 1),
  -- くり返しの期間（頻度・量）
  period       VARCHAR(5)    CHECK (period IN ('week', 'month')),
  -- 何の合計か（量）：総挙上量（kg）・運動時間（分）・距離（km）
  metric       VARCHAR(10)   CHECK (metric IN ('volume', 'duration', 'distance')),
  -- 目標値（日数・kg・分・km）
  target_value NUMERIC(10,3) NOT NULL CHECK (target_value > 0),
  -- 対象の種目（重量は必須、量は任意）。退会のとき、目標と自分専用の種目が同じ DELETE 文の中で消えるので NO ACTION
  exercise_id  BIGINT        REFERENCES exercises (id) ON DELETE NO ACTION,
  -- 対象の部位（量のときに任意）
  body_part    VARCHAR(10)
    CHECK (body_part IN ('chest', 'back', 'legs', 'shoulders', 'arms', 'abs', 'full_body', 'cardio')),
  -- 目標を作った日（日本時間）
  started_on   DATE          NOT NULL,
  -- 期限（重量・体重のときに任意）。今日より後の日付はアプリで確かめる
  deadline     DATE,
  -- 達成した日（重量・体重）。NULL なら未達成
  achieved_on  DATE,
  visibility   VARCHAR(10)   NOT NULL DEFAULT 'private'
    CHECK (visibility IN ('public', 'followers', 'private')),
  created_at   TIMESTAMPTZ   NOT NULL,
  updated_at   TIMESTAMPTZ   NOT NULL,
  -- 種類ごとの決まり（docs/database.md「goals」の表）
  CONSTRAINT ck_goals_type_columns CHECK (
    CASE goal_type
      WHEN 'frequency' THEN
        period IS NOT NULL AND metric IS NULL AND exercise_id IS NULL AND body_part IS NULL
        AND deadline IS NULL AND achieved_on IS NULL
        AND target_value = TRUNC(target_value)
        AND target_value BETWEEN 1 AND (CASE period WHEN 'week' THEN 7 ELSE 31 END)
      WHEN 'volume' THEN
        period IS NOT NULL AND metric IS NOT NULL AND NOT (exercise_id IS NOT NULL AND body_part IS NOT NULL)
        AND deadline IS NULL AND achieved_on IS NULL
        AND CASE metric
              -- lb で入力した 1lb ＝ 0.454kg まで受ける
              WHEN 'volume'   THEN target_value BETWEEN 0.453 AND 999999
              WHEN 'duration' THEN target_value = TRUNC(target_value) AND target_value BETWEEN 1 AND 44640
              ELSE target_value BETWEEN 0.01 AND 15500
            END
      WHEN 'weight' THEN
        period IS NULL AND metric IS NULL AND exercise_id IS NOT NULL AND body_part IS NULL
        AND target_value BETWEEN 0.226 AND 500
      WHEN 'body_weight' THEN
        period IS NULL AND metric IS NULL AND exercise_id IS NULL AND body_part IS NULL
        AND target_value BETWEEN 19.95 AND 300
        -- 体重の目標は公開できない
        AND visibility = 'private'
    END
  )
);

-- 目標一覧・達成済み以外の数
CREATE INDEX ix_goals_user ON goals (user_id);
-- 種目を消せるかの確認
CREATE INDEX ix_goals_exercise ON goals (exercise_id);

-- くり返しの目標（頻度・量）の、週・月ごとの達成
CREATE TABLE goal_achievements (
  id           BIGINT      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  goal_id      BIGINT      NOT NULL REFERENCES goals (id) ON DELETE CASCADE,
  -- 達成した期間の初日（週なら月曜日、月なら1日）
  period_start DATE        NOT NULL,
  -- その期間の記録の保存で 100% になった日（日本時間）
  achieved_on  DATE        NOT NULL,
  created_at   TIMESTAMPTZ NOT NULL,
  -- 1つの期間に1回だけ。INSERT … ON CONFLICT DO NOTHING で入れ、行を作れたときだけ通知を作る
  UNIQUE (goal_id, period_start)
);

-- 目標への応援
CREATE TABLE goal_cheers (
  id         BIGINT      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  goal_id    BIGINT      NOT NULL REFERENCES goals (id) ON DELETE CASCADE,
  -- 応援した人
  user_id    BIGINT      NOT NULL REFERENCES users (id) ON DELETE CASCADE,
  created_at TIMESTAMPTZ NOT NULL,
  -- 1人1目標につき1回
  UNIQUE (goal_id, user_id)
);

-- 退会のときの CASCADE
CREATE INDEX ix_goal_cheers_user ON goal_cheers (user_id);

-- 通知に、対象の目標と、くり返しの目標のどの期間の達成かの列を足す。目標・達成を消すと通知も消える
ALTER TABLE notifications
  ADD COLUMN goal_id BIGINT REFERENCES goals (id) ON DELETE CASCADE,
  ADD COLUMN goal_achievement_id BIGINT REFERENCES goal_achievements (id) ON DELETE CASCADE;
CREATE INDEX ix_notifications_goal ON notifications (goal_id);
CREATE INDEX ix_notifications_goal_achievement ON notifications (goal_achievement_id);

-- 種類ごとに値を入れる列の決まりを、goal_id・goal_achievement_id を含めて作り直す（docs/database.md「notifications」の表）
ALTER TABLE notifications DROP CONSTRAINT ck_notifications_columns;
ALTER TABLE notifications ADD CONSTRAINT ck_notifications_columns CHECK (
  CASE type
    WHEN 'like'            THEN actor_id IS NOT NULL AND workout_id IS NOT NULL AND comment_id IS NULL
                                AND goal_id IS NULL AND goal_achievement_id IS NULL
    WHEN 'comment'         THEN actor_id IS NOT NULL AND workout_id IS NOT NULL AND comment_id IS NOT NULL
                                AND goal_id IS NULL AND goal_achievement_id IS NULL
    WHEN 'reply'           THEN actor_id IS NOT NULL AND workout_id IS NOT NULL AND comment_id IS NOT NULL
                                AND goal_id IS NULL AND goal_achievement_id IS NULL
    WHEN 'follow'          THEN actor_id IS NOT NULL AND workout_id IS NULL AND comment_id IS NULL
                                AND goal_id IS NULL AND goal_achievement_id IS NULL
    WHEN 'follow_request'  THEN actor_id IS NOT NULL AND workout_id IS NULL AND comment_id IS NULL
                                AND goal_id IS NULL AND goal_achievement_id IS NULL
    WHEN 'follow_accepted' THEN actor_id IS NOT NULL AND workout_id IS NULL AND comment_id IS NULL
                                AND goal_id IS NULL AND goal_achievement_id IS NULL
    -- 達成：くり返しの目標なら、どの期間の達成か（goal_achievement_id）も入れる
    WHEN 'goal_achieved'   THEN actor_id IS NULL AND workout_id IS NULL AND comment_id IS NULL
                                AND goal_id IS NOT NULL
    WHEN 'goal_cheer'      THEN actor_id IS NOT NULL AND workout_id IS NULL AND comment_id IS NULL
                                AND goal_id IS NOT NULL AND goal_achievement_id IS NULL
  END
);
