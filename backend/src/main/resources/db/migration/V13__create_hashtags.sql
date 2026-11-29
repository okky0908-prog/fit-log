-- ハッシュタグ（docs/database.md「hashtags」「workout_hashtags」）と、ひとことの部分一致検索の索引（pg_bigm）。
-- ハッシュタグの取り出しと正規化（NFKC・小文字）はアプリの1か所（HashtagRules）で行う。この版より前に作った記録のハッシュタグは取り出さない（docs/test-plan.md 8.5）
CREATE TABLE hashtags (
  id         BIGINT      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  name       VARCHAR(30) NOT NULL UNIQUE CHECK (LENGTH(name) >= 1),
  created_at TIMESTAMPTZ NOT NULL
);

CREATE TABLE workout_hashtags (
  workout_id BIGINT NOT NULL REFERENCES workouts (id) ON DELETE CASCADE,
  hashtag_id BIGINT NOT NULL REFERENCES hashtags (id) ON DELETE CASCADE,
  PRIMARY KEY (workout_id, hashtag_id)
);
-- ハッシュタグでの検索（F-26）は hashtag_id から引く
CREATE INDEX ix_workout_hashtags_hashtag ON workout_hashtags (hashtag_id, workout_id);

-- ひとことの検索（F-25）。大文字・小文字を区別しないため LOWER(body) に索引を作る（docs/database.md「日本語の部分一致検索」）
CREATE INDEX idx_workouts_body_bigm ON workouts USING gin (LOWER(body) gin_bigm_ops);
