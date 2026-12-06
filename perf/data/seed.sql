-- パフォーマンステストのデータを入れる（docs/performance-test-plan.md「4. テストデータ」）。
-- perf/setup-db.sh が、作り直したばかりの fitlog_perf に、規模（基準・10倍）に合わせた psql の変数を付けて実行する。直接は実行しない。
--
-- 変数:
--   users        ユーザー数
--   heavy_users  よく使う人の数（perf00001〜。1年に約300件の記録。perf00001 だけは3年分の約900件）
--   follows      1人がランダムにフォローする人数（重なりは捨てるので、実際は少し減る）
--
-- 特別なデータ（偏りのあるデータ。k6 のシナリオからユーザー名で使う）:
--   perf00001  全員をフォローしている（フォロー中のタイムラインが一番重い）。記録は3年分（推移の「すべて」・自己ベストの印が一番重い）
--   perf00002  全員からフォローされている。記録にナイストレーニング（50件）・コメント（10件）が集まる
--   ひとこと    7割の記録にあり、4分の1ほどが短い語（「胸」「脚の」）を含む（pg_bigm で当てはまる行が多い語）
--
-- ユーザーはすべて perf<5桁の番号>（メールアドレスは perf<番号>@example.com）、パスワードは password123。
-- 1割（番号が10の倍数）は鍵アカウント、20人に1人（番号が20の倍数）は単位を lb・マイルにする。
--
-- 乱数は、行の ID などから md5 で決める（pg_temp.r）。実行計画や行を作る順番によらず、何度作り直しても同じデータになる
-- （直す前と後を同じデータで比べるため）。日付だけは「実行した日から過去」なので、作り直すとずれる。

\set ON_ERROR_STOP on

-- 開発用の DB（fitlog）などに間違って入れないよう、fitlog_perf 以外と、すでにデータがある DB では止める
DO $$
BEGIN
  IF current_database() <> 'fitlog_perf' THEN
    RAISE EXCEPTION 'この SQL は fitlog_perf でだけ実行できます（今の DB: %）', current_database();
  END IF;
  IF EXISTS (SELECT 1 FROM users) THEN
    RAISE EXCEPTION 'users にすでにデータがあります。perf/setup-db.sh で DB ごと作り直してください';
  END IF;
END
$$;

-- 0 以上 1 未満の、key で決まる値（同じ key なら必ず同じ値）
CREATE FUNCTION pg_temp.r(key text) RETURNS double precision
  LANGUAGE sql IMMUTABLE
  AS $$ SELECT ('x' || substr(md5(key), 1, 8))::bit(32)::bigint / 4294967296.0 $$;

-- 日本時間の今日と、最初から用意された種目（記録方式ごと）。種目の ID はマイグレーションで決まるので、名前と記録方式で引く
SELECT (now() AT TIME ZONE 'Asia/Tokyo')::date AS today \gset
SELECT array_agg(id ORDER BY id) FILTER (WHERE record_type = 'weight_reps') AS weight_reps_ids,
       array_agg(id ORDER BY id) FILTER (WHERE record_type = 'reps') AS reps_ids,
       array_agg(id ORDER BY id) FILTER (WHERE record_type = 'time_distance' AND NOT is_running) AS cardio_ids,
       min(id) FILTER (WHERE is_running) AS running_id,
       min(id) FILTER (WHERE name = 'ベンチプレス') AS bench_id
  FROM exercises
 WHERE owner_id IS NULL \gset

BEGIN;

-- ユーザー。記録（最大で3年前から）より前に、1分おきに登録したことにする
INSERT INTO users (username, display_name, email, email_verified_at, password_hash, bio,
                   is_private, weight_unit, distance_unit, created_at, updated_at)
SELECT 'perf' || lpad(n::text, 5, '0'),
       '性能テスト ' || n,
       'perf' || lpad(n::text, 5, '0') || '@example.com',
       t,
       -- password123 の BCrypt のハッシュ（強さ 10。アプリの BCryptPasswordEncoder の既定と同じ）
       '$2a$10$w2MWtODBTa.hQ2xW./6fR.MjhbPodj2bRhFrpdTaVZ3JCZ6xurrEy',
       CASE WHEN n % 3 = 0 THEN '性能テスト用のユーザーです。' END,
       n % 10 = 0,
       CASE WHEN n % 20 = 0 THEN 'lb' ELSE 'kg' END,
       CASE WHEN n % 20 = 0 THEN 'mi' ELSE 'km' END,
       t, t
  FROM generate_series(1, :users) AS n,
       LATERAL (SELECT now() - interval '1100 days' + n * interval '1 minute' AS t) AS c
 ORDER BY n;

-- 記録の計画。よく使う人は1年に300件（perf00001 は3年で900件）、ほかの人は1年に30件を、期間に均等に並べる。
-- ID は投稿日時の順に振る（タイムラインの並びと同じ順にするため）
CREATE TEMP TABLE w_plan AS
SELECT row_number() OVER (ORDER BY created_at, user_id, i) AS id, *
  FROM (
    SELECT u.id AS user_id, i, p.span, p.heavy,
           d.performed_on,
           -- 実施日の夜（日本時間 18〜22時）に投稿したことにする。今日の分は、今より前にする
           least((d.performed_on + time '18:00' + pg_temp.r(k || 't') * interval '4 hours') AT TIME ZONE 'Asia/Tokyo',
                 now() - interval '1 minute') AS created_at,
           CASE WHEN pg_temp.r(k || 'v') < 0.7 THEN 'public'
                WHEN pg_temp.r(k || 'v') < 0.9 THEN 'followers'
                ELSE 'private' END AS visibility,
           CASE WHEN pg_temp.r(k || 'm') < 0.6 THEN 30 + floor(pg_temp.r(k || 'mm') * 91)::int END AS duration_min,
           pg_temp.r(k || 'b') < 0.7 AS has_body,
           floor(pg_temp.r(k || 'p') * 12)::int AS phrase,
           floor(pg_temp.r(k || 'h') * 10)::int AS tag_start,
           1 + floor(pg_temp.r(k || 'hn') * 3)::int AS tag_count,
           -- 種目の数：よく使う人は 5〜7、ほかの人は 3〜6。2割の記録は、最後の種目をランニングにする
           CASE WHEN p.heavy THEN 5 + floor(pg_temp.r(k || 'e') * 3)::int
                ELSE 3 + floor(pg_temp.r(k || 'e') * 4)::int END AS exercise_count,
           pg_temp.r(k || 'run') < 0.2 AS has_run,
           -- 期間のはじめを 0、今日を 1 とした位置（重量を少しずつ伸ばし、自己ベストが更新されるようにする）
           1 - (:'today'::date - d.performed_on)::double precision / p.span AS progress
      FROM users AS u
     CROSS JOIN LATERAL (
       SELECT CASE WHEN u.id = 1 THEN 900 WHEN u.id <= :heavy_users THEN 300 ELSE 30 END AS cnt,
              CASE WHEN u.id = 1 THEN 1095 ELSE 365 END AS span,
              u.id <= :heavy_users AS heavy
     ) AS p
     CROSS JOIN LATERAL generate_series(1, p.cnt) AS i
     CROSS JOIN LATERAL (
       SELECT :'today'::date - (p.span::bigint * (p.cnt - i) / p.cnt)::int AS performed_on,
              u.id || ':' || i AS k
     ) AS d
  ) AS x;

-- ひとことの文とハッシュタグ（ハッシュタグは # を除き、小文字にした名前で保存する。HashtagRules と同じ）
CREATE TEMP TABLE phrases (i int PRIMARY KEY, text text);
INSERT INTO phrases VALUES
  (0, '胸の日。ベンチプレスが少しずつ伸びてきた'), (1, '脚の日！スクワットで追い込んだ'),
  (2, '背中と肩。フォームを意識して丁寧に'), (3, '朝ラン。少し肌寒いけど気持ちよかった'),
  (4, '軽めに調整。明日に備える'), (5, '胸と腕。久しぶりにディップスも'),
  (6, '脚のトレーニング、レッグプレスを増やした'), (7, '体幹メイン。プランクがきつい'),
  (8, '仕事帰りにジムへ。短時間で集中'), (9, '休み明けで重く感じた'),
  (10, '胸の張りがいい感じ'), (11, '脚の筋肉痛がまだ残っている');
CREATE TEMP TABLE tags (i int PRIMARY KEY, name text);
INSERT INTO tags VALUES
  (0, '筋トレ'), (1, '胸の日'), (2, '脚の日'), (3, 'ランニング'), (4, 'ベンチプレス'),
  (5, '朝活'), (6, '背中の日'), (7, '減量'), (8, 'ジム'), (9, 'fitlog');

-- 記録の j 番目（0 から）のハッシュタグの番号。3 ずつずらすので、1つの記録の中で重ならない（10 と 3 は互いに素）
CREATE FUNCTION pg_temp.tag(tag_start int, j int) RETURNS int
  LANGUAGE sql IMMUTABLE
  AS $$ SELECT (tag_start + j * 3) % 10 $$;

INSERT INTO workouts (id, user_id, performed_on, body, duration_min, visibility, created_at, updated_at)
OVERRIDING SYSTEM VALUE
SELECT w.id, w.user_id, w.performed_on,
       CASE WHEN w.has_body THEN
         ph.text || ' ' || (SELECT string_agg('#' || t.name, ' ' ORDER BY j)
                              FROM generate_series(0, w.tag_count - 1) AS j
                              JOIN tags AS t ON t.i = pg_temp.tag(w.tag_start, j))
       ELSE '' END,
       w.duration_min, w.visibility, w.created_at, w.created_at
  FROM w_plan AS w
  JOIN phrases AS ph ON ph.i = w.phrase
 ORDER BY w.id;

INSERT INTO hashtags (name, created_at)
SELECT name, now() - interval '1100 days' FROM tags ORDER BY i;

INSERT INTO workout_hashtags (workout_id, hashtag_id)
SELECT w.id, h.id
  FROM w_plan AS w
 CROSS JOIN LATERAL generate_series(0, w.tag_count - 1) AS j
  JOIN tags AS t ON t.i = pg_temp.tag(w.tag_start, j)
  JOIN hashtags AS h ON h.name = t.name
 WHERE w.has_body;

-- 記録の種目。重量 × 回数を 75%・回数のみを 20%・ランニング以外の有酸素を 5% の割合で選ぶ
CREATE TEMP TABLE we_plan AS
SELECT row_number() OVER (ORDER BY w.id, o) AS id, w.id AS workout_id, o AS sort_order, w.heavy, w.progress,
       CASE
         WHEN w.has_run AND o = w.exercise_count THEN :running_id
         WHEN pg_temp.r(k || 'k') < 0.75 THEN
           (:'weight_reps_ids'::bigint[])[1 + floor(pg_temp.r(k || 'x') * cardinality(:'weight_reps_ids'::bigint[]))::int]
         WHEN pg_temp.r(k || 'k') < 0.95 THEN
           (:'reps_ids'::bigint[])[1 + floor(pg_temp.r(k || 'x') * cardinality(:'reps_ids'::bigint[]))::int]
         ELSE
           (:'cardio_ids'::bigint[])[1 + floor(pg_temp.r(k || 'x') * cardinality(:'cardio_ids'::bigint[]))::int]
       END AS exercise_id
  FROM w_plan AS w
 CROSS JOIN LATERAL generate_series(1, w.exercise_count) AS o
 CROSS JOIN LATERAL (SELECT w.id || ':' || o AS k) AS kk;

-- 種目の行は、記録の持ち主・実施日・投稿日時の写しを持つ（V17。最大重量はセットを入れたあとに入れる）
INSERT INTO workout_exercises (id, workout_id, exercise_id, sort_order, user_id, performed_on, created_at)
OVERRIDING SYSTEM VALUE
SELECT we.id, we.workout_id, we.exercise_id, we.sort_order, w.user_id, w.performed_on, w.created_at
  FROM we_plan AS we
  JOIN w_plan AS w ON w.id = we.workout_id
 ORDER BY we.id;

-- セット。よく使う人は 4〜6 セット、ほかの人は 3〜5 セット。ランニングは1セット
INSERT INTO workout_sets (workout_exercise_id, sort_order, weight_kg, reps, duration_sec, distance_km)
SELECT we.id, s,
       CASE WHEN e.record_type = 'weight_reps' THEN
         -- 種目ごとの基準の重さ（20〜99kg）を、期間のはじめの 75% から今の 110% まで伸ばす。2.5kg 単位
         greatest(2.5, round(((20 + (e.id * 13) % 80) * (0.75 + 0.35 * we.progress)
                              + pg_temp.r(k || 'w') * 5)::numeric / 2.5) * 2.5)
       END,
       CASE WHEN e.record_type = 'weight_reps' THEN 5 + floor(pg_temp.r(k || 'r') * 8)::int
            WHEN e.record_type = 'reps' THEN 5 + floor(pg_temp.r(k || 'r') * 26)::int END,
       CASE WHEN e.record_type = 'time_distance' THEN sec END,
       CASE WHEN e.is_running THEN round((sec / (300 + pg_temp.r(k || 'pace') * 120))::numeric, 2)
            WHEN e.record_type = 'time_distance' AND pg_temp.r(k || 'd') < 0.5 THEN round((sec / 240.0)::numeric, 2) END
  FROM we_plan AS we
  JOIN exercises AS e ON e.id = we.exercise_id
 CROSS JOIN LATERAL generate_series(1,
         CASE WHEN e.is_running THEN 1
              WHEN we.heavy THEN 4 + floor(pg_temp.r(we.id || 's') * 3)::int
              ELSE 3 + floor(pg_temp.r(we.id || 's') * 3)::int END) AS s
 CROSS JOIN LATERAL (SELECT we.id || ':' || s AS k) AS kk
 CROSS JOIN LATERAL (
   SELECT CASE WHEN e.is_running THEN 1200 + floor(pg_temp.r(kk.k || 't') * 2400)::int
               ELSE 600 + floor(pg_temp.r(kk.k || 't') * 1800)::int END AS sec
 ) AS t
 ORDER BY we.id, s;

-- 種目の行の最大重量（回数が1回以上のセット。アプリの WorkoutRepository が保存のときに入れるのと同じ決まり。V17）
UPDATE workout_exercises AS we
   SET max_weight_kg = m.max_weight_kg
  FROM (SELECT workout_exercise_id, max(weight_kg) AS max_weight_kg
          FROM workout_sets
         WHERE weight_kg IS NOT NULL AND reps >= 1
         GROUP BY workout_exercise_id) AS m
 WHERE m.workout_exercise_id = we.id;

-- フォロー。perf00001 は全員を、全員が perf00002 を、さらに1人ずつランダムな相手をフォローする。
-- 鍵アカウントへのフォローは、2割を承認待ちにする（perf00001 のフォローはすべて承認済み）
INSERT INTO follows (follower_id, followee_id, status, created_at, accepted_at)
SELECT f, t,
       CASE WHEN t % 10 = 0 AND f <> 1 AND pg_temp.r(f || '>' || t) < 0.2 THEN 'pending' ELSE 'accepted' END,
       c, CASE WHEN t % 10 = 0 AND f <> 1 AND pg_temp.r(f || '>' || t) < 0.2 THEN NULL ELSE c END
  FROM (
    SELECT 1 AS f, n AS t FROM generate_series(2, :users) AS n
    UNION ALL
    SELECT n, 2 FROM generate_series(1, :users) AS n WHERE n <> 2
    UNION ALL
    SELECT u, 1 + floor(pg_temp.r(u || ':' || j || 'f') * :users)::bigint
      FROM generate_series(1, :users) AS u, generate_series(1, :follows) AS j
  ) AS x
 CROSS JOIN LATERAL (SELECT now() - interval '1000 days' * pg_temp.r(f || '>' || t || 'c') AS c) AS cc
 WHERE f <> t
ON CONFLICT DO NOTHING;

-- ナイストレーニング。自分のみ以外の記録に、ほかの人が平均3件（perf00002 の記録には50件）付ける
INSERT INTO likes (workout_id, user_id, created_at)
SELECT w.id, liker, least(w.created_at + pg_temp.r(w.id || ':' || j || 'lt') * interval '2 days', now())
  FROM w_plan AS w
 CROSS JOIN LATERAL generate_series(1,
         CASE WHEN w.user_id = 2 THEN 50 ELSE floor(pg_temp.r(w.id || 'nl') * 7)::int END) AS j
 CROSS JOIN LATERAL (SELECT 1 + floor(pg_temp.r(w.id || ':' || j || 'l') * :users)::bigint AS liker) AS l
 WHERE w.visibility <> 'private' AND liker <> w.user_id
 ORDER BY w.id, j
ON CONFLICT DO NOTHING;

-- コメント。自分のみ以外の記録に、ほかの人が平均1件（perf00002 の記録には10件）書く
INSERT INTO comments (workout_id, user_id, body, created_at)
SELECT w.id, writer, '性能テストのコメントです。お疲れさまでした！',
       least(w.created_at + pg_temp.r(w.id || ':' || j || 'ct') * interval '2 days', now())
  FROM w_plan AS w
 CROSS JOIN LATERAL generate_series(1,
         CASE WHEN w.user_id = 2 THEN 10 ELSE floor(pg_temp.r(w.id || 'nc') * 3)::int END) AS j
 CROSS JOIN LATERAL (SELECT 1 + floor(pg_temp.r(w.id || ':' || j || 'c') * :users)::bigint AS writer) AS c
 WHERE w.visibility <> 'private' AND writer <> w.user_id
 ORDER BY 4, 1;

-- 返信。5件に1件のコメントに、記録を書いた人が返信する
INSERT INTO comments (workout_id, user_id, parent_id, reply_to_user_id, body, created_at)
SELECT c.workout_id, w.user_id, c.id, c.user_id, 'ありがとうございます！',
       least(c.created_at + interval '1 hour', now())
  FROM comments AS c
  JOIN workouts AS w ON w.id = c.workout_id
 WHERE c.id % 5 = 0
 ORDER BY c.id;

-- 体重。よく使う人は毎日（perf00001 は3年分）、ほかの人は週に1回、1年分。半分の人は体脂肪率も入れる
INSERT INTO body_records (user_id, recorded_on, weight_kg, body_fat_pct, created_at, updated_at)
SELECT u.id, :'today'::date - off,
       round((60 + u.id % 20 + 3.0 * off / p.span + pg_temp.r(u.id || ':' || off || 'bw'))::numeric, 1),
       CASE WHEN u.id % 2 = 0 THEN round((15 + u.id % 10 + pg_temp.r(u.id || ':' || off || 'bf'))::numeric, 1) END,
       ts, ts
  FROM users AS u
 CROSS JOIN LATERAL (
   SELECT CASE WHEN u.id = 1 THEN 1095 ELSE 365 END AS span,
          CASE WHEN u.id <= :heavy_users THEN 1 ELSE 7 END AS step
 ) AS p
 CROSS JOIN LATERAL generate_series(0, p.span - 1, p.step) AS off
 CROSS JOIN LATERAL (
   SELECT least(((:'today'::date - off) + time '07:00') AT TIME ZONE 'Asia/Tokyo', now()) AS ts
 ) AS t
 ORDER BY ts, u.id;

-- 目標。全員に毎週の頻度、半分の人に毎月の走行距離・体重、よく使う人の半分にベンチプレスの重量（4種類を混ぜる）
INSERT INTO goals (user_id, goal_type, name, period, metric, target_value, exercise_id,
                   started_on, deadline, visibility, created_at, updated_at)
SELECT user_id, goal_type, name, period, metric, target_value, exercise_id,
       :'today'::date - 60, deadline, visibility, ts, ts
  FROM (
    SELECT u.id AS user_id, 'frequency' AS goal_type, '週3回ジムに行く' AS name, 'week' AS period,
           NULL AS metric, 3::numeric AS target_value, NULL::bigint AS exercise_id, NULL::date AS deadline,
           CASE WHEN pg_temp.r(u.id || 'g1') < 0.5 THEN 'public' ELSE 'followers' END AS visibility
      FROM users AS u
    UNION ALL
    SELECT u.id, 'volume', '月に50km走る', 'month', 'distance', 50, NULL, NULL, 'public'
      FROM users AS u WHERE pg_temp.r(u.id || 'g2') < 0.5
    UNION ALL
    SELECT u.id, 'weight', 'ベンチプレス120kg', NULL, NULL, 120, :bench_id, :'today'::date + 90, 'public'
      FROM users AS u WHERE u.id <= :heavy_users AND pg_temp.r(u.id || 'g3') < 0.5
    UNION ALL
    SELECT u.id, 'body_weight', '体重65kg', NULL, NULL, 65, NULL, NULL, 'private'
      FROM users AS u WHERE pg_temp.r(u.id || 'g4') < 0.5
  ) AS g
 CROSS JOIN LATERAL (SELECT now() - interval '60 days' AS ts) AS t
 ORDER BY user_id, goal_type;

-- 応援。公開した目標の3割に、ほかの人が5件
INSERT INTO goal_cheers (goal_id, user_id, created_at)
SELECT g.id, 1 + floor(pg_temp.r(g.id || ':' || j || 'ch') * :users)::bigint, now() - interval '30 days'
  FROM goals AS g
 CROSS JOIN generate_series(1, 5) AS j
 WHERE g.visibility = 'public' AND pg_temp.r(g.id || 'ch') < 0.3
   AND 1 + floor(pg_temp.r(g.id || ':' || j || 'ch') * :users)::bigint <> g.user_id
ON CONFLICT DO NOTHING;

-- 通知。ナイストレーニング・コメント・フォロー・フォローのリクエストから作る。2割を未読にする
INSERT INTO notifications (recipient_id, actor_id, type, workout_id, comment_id, created_at, read_at)
SELECT recipient_id, actor_id, type, workout_id, comment_id, created_at,
       CASE WHEN pg_temp.r(type || ':' || src_id || 'rd') < 0.2 THEN NULL
            ELSE least(created_at + interval '1 hour', now()) END
  FROM (
    SELECT w.user_id AS recipient_id, l.user_id AS actor_id, 'like' AS type, w.id AS workout_id,
           NULL::bigint AS comment_id, l.created_at, l.id AS src_id
      FROM likes AS l JOIN workouts AS w ON w.id = l.workout_id
    UNION ALL
    SELECT w.user_id, c.user_id, 'comment', w.id, c.id, c.created_at, c.id
      FROM comments AS c JOIN workouts AS w ON w.id = c.workout_id
     WHERE c.parent_id IS NULL
    UNION ALL
    SELECT c.reply_to_user_id, c.user_id, 'reply', c.workout_id, c.id, c.created_at, c.id
      FROM comments AS c
     WHERE c.parent_id IS NOT NULL AND c.reply_to_user_id <> c.user_id
    UNION ALL
    SELECT f.followee_id, f.follower_id,
           CASE f.status WHEN 'accepted' THEN 'follow' ELSE 'follow_request' END,
           NULL, NULL, f.created_at, f.id
      FROM follows AS f
  ) AS n
 ORDER BY created_at, type, src_id;

-- ID を明示して入れた表は、ID の続きを合わせる（アプリが次に入れる行の ID が重ならないように）
SELECT setval(pg_get_serial_sequence('workouts', 'id'), (SELECT max(id) FROM workouts));
SELECT setval(pg_get_serial_sequence('workout_exercises', 'id'), (SELECT max(id) FROM workout_exercises));

COMMIT;

-- 大量に入れたあとは統計情報を取り直す（古い統計のままだと、実行計画が実際と違ってしまう）
VACUUM ANALYZE;

-- 入ったデータの件数
SELECT 'users' AS "テーブル", count(*) AS "件数" FROM users
UNION ALL SELECT 'workouts', count(*) FROM workouts
UNION ALL SELECT 'workout_exercises', count(*) FROM workout_exercises
UNION ALL SELECT 'workout_sets', count(*) FROM workout_sets
UNION ALL SELECT 'workout_hashtags', count(*) FROM workout_hashtags
UNION ALL SELECT 'follows', count(*) FROM follows
UNION ALL SELECT 'likes', count(*) FROM likes
UNION ALL SELECT 'comments', count(*) FROM comments
UNION ALL SELECT 'body_records', count(*) FROM body_records
UNION ALL SELECT 'goals', count(*) FROM goals
UNION ALL SELECT 'goal_cheers', count(*) FROM goal_cheers
UNION ALL SELECT 'notifications', count(*) FROM notifications;

-- よく使う人・perf00001 の記録の量（計画書の「1年に約300件・約1万セット」と比べる）
SELECT CASE WHEN w.user_id = 1 THEN 'perf00001（3年分）'
            WHEN w.user_id <= :heavy_users THEN 'よく使う人（1人あたり）'
            ELSE 'ほかの人（1人あたり）' END AS "人",
       round(count(DISTINCT w.id)::numeric / count(DISTINCT w.user_id), 0) AS "記録",
       round(count(s.id)::numeric / count(DISTINCT w.user_id), 0) AS "セット"
  FROM workouts AS w
  JOIN workout_exercises AS we ON we.workout_id = w.id
  JOIN workout_sets AS s ON s.workout_exercise_id = we.id
 GROUP BY 1
 ORDER BY 1;
