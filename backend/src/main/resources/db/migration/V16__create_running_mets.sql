-- ランニングの速さごとの METs（docs/database.md「running_mets」）。ランニングの種目で距離のあるセットは、速さ（km/時）に応じた METs を使う（F-86）。
-- 値は Compendium of Physical Activities（2011）のランニング（時速 4〜14 マイル）を km/時にしたもの。6.4km/時より遅いときも 6.0 にする
CREATE TABLE running_mets (
  -- この速さ（km/時）以上なら、この METs を使う
  min_speed_kmh NUMERIC(4,1) PRIMARY KEY CHECK (min_speed_kmh >= 0),
  mets          NUMERIC(3,1) NOT NULL CHECK (mets > 0)
);

INSERT INTO running_mets (min_speed_kmh, mets) VALUES
  (0.0, 6.0),
  (8.0, 8.3),
  (8.4, 9.0),
  (9.7, 9.8),
  (10.8, 10.5),
  (11.3, 11.0),
  (12.1, 11.5),
  (12.9, 11.8),
  (13.8, 12.3),
  (14.5, 12.8),
  (16.1, 14.5),
  (17.7, 16.0),
  (19.3, 19.0),
  (20.9, 19.8),
  (22.5, 23.0);
