// k6 のシナリオで共通に使う、API の呼び出しと利用者の操作（docs/performance-test-plan.md「6. シナリオ」）。
//
// 環境変数（perf/run.sh が渡す）:
//   BASE_URL     接続先（既定は Docker の中から Mac のバックエンドを指す http://host.docker.internal:8080）
//   USERS        テストデータのユーザー数（perf/setup-db.sh の規模。基準は 300、10倍は 3000）
//   HEAVY_USERS  よく使う人の数（perf00001〜。基準は 30、10倍は 300）
//
// それぞれの VU（仮想の利用者）は、自分の番号に対応するテスト用ユーザー（perf00001〜）でログインする。
// 3割の VU は、よく使う人（1年分の記録がある人。集計・推移・自己ベストの印が重い）になる（計画書 6.1）。
// VU ごとに実行環境が別なので、下の session は VU ごとに別の値を持つ。

import http, { type RefinedResponse, type ResponseType } from 'k6/http';
import { check, sleep } from 'k6';
import { Gauge } from 'k6/metrics';

export const BASE_URL = __ENV.BASE_URL || 'http://host.docker.internal:8080';
export const USERS = parseInt(__ENV.USERS || '300', 10);
export const HEAVY_USERS = parseInt(__ENV.HEAVY_USERS || '30', 10);
const PASSWORD = 'password123';

// 特別なユーザー（perf/data/seed.sql）。perf00001 は全員をフォローし、記録は3年分。perf00002 の記録にはナイストレーニング・コメントが集まる
export const HEAVIEST = 1;
export const POPULAR = 2;

// アクセストークンの有効期限は15分（application.yml の app.jwt.expiration）。切れる少し前に再発行する
const REFRESH_AFTER_MS = 14 * 60 * 1000;

// 集計・推移の API。合格の基準を API ごとにも付ける（計画書 1章。1年分の記録でも p95 < 500ms）
export const STATS_API_NAMES: readonly string[] = [
  'GET /api/stats/weekly',
  'GET /api/stats/monthly',
  'GET /api/stats/calendar',
  'GET /api/stats/running',
  'GET /api/stats/exercises',
  'GET /api/stats/exercises/{exerciseId}',
  'GET /api/body-records/trend',
];

// API ごとに応答時間を分けて見るための名前（k6 の name タグ）。ID などが入った URL ごとに分かれないよう、形でまとめる
export const API_NAMES: readonly string[] = [
  'POST /api/auth/login',
  'POST /api/auth/refresh',
  'GET /api/timeline',
  'GET /api/timeline/all',
  'GET /api/timeline/new-count',
  'GET /api/timeline/all/new-count',
  'GET /api/stats/this-week',
  'GET /api/workouts/{workoutId}',
  'GET /api/workouts/{workoutId}/comments',
  'POST /api/workouts/{workoutId}/comments',
  'POST /api/workouts/{workoutId}/likes',
  'DELETE /api/workouts/{workoutId}/likes',
  'GET /api/exercises/recent',
  'POST /api/workouts',
  ...STATS_API_NAMES,
  'GET /api/goals',
  'GET /api/users/{username}',
  'GET /api/users/{username}/workouts',
  'GET /api/users/{username}/goals',
  'GET /api/users/{username}/followers',
  'GET /api/users/{username}/following',
  'POST /api/users/{username}/follow',
  'DELETE /api/users/{username}/follow',
  'GET /api/workouts/search',
  'GET /api/users/search',
  'GET /api/notifications',
  'POST /api/notifications/read',
  'GET /api/notifications/unread-count',
];

// ---- API の応答の形（使う項目だけ。docs/openapi.yaml） ----

interface WorkoutCard {
  id: number;
  likedByMe?: boolean;
  mine?: boolean;
  author?: { username: string };
}

interface Page<T> {
  items: T[];
  hasNext: boolean;
  nextCursor: string | null;
}

interface WorkoutSet {
  weightKg: number | null;
  reps: number | null;
  durationSec: number | null;
  distanceKm: number | null;
}

interface Workout {
  id: number;
  exercises: { exerciseId: number; sets: WorkoutSet[] }[];
}

interface UsedExercise {
  exercise: { id: number };
}

interface Notification {
  id: number;
}

interface Measurement {
  statistic: string;
  value: number;
}

/** この VU のログインの状態と、見たことのある記録 */
interface Session {
  n: number;
  username: string;
  token: string;
  issuedAt: number;
  latestWorkoutId: number;
  workouts: WorkoutCard[];
  /** 自分が記録した種目（推移を見るときに選ぶ） */
  exerciseIds: number[];
}

type Method = 'POST' | 'DELETE';
type Response = RefinedResponse<ResponseType | undefined>;

let session: Session | null = null;

/** ログインしたあとの session（ログインの前に呼ばれたら、シナリオの書き間違い） */
function current(): Session {
  if (session === null) throw new Error('ログインの前に API を呼んでいます（先に ensureLoggedIn を呼ぶ）');
  return session;
}

export function username(n: number): string {
  return 'perf' + String(n).padStart(5, '0');
}

function randomInt(min: number, max: number): number {
  return min + Math.floor(Math.random() * (max - min + 1));
}

function pick<T>(list: readonly T[]): T {
  return list[Math.floor(Math.random() * list.length)];
}

/** 日本時間の今日（YYYY-MM-DD）から days 日ずらした日 */
function tokyoDate(days = 0): string {
  return new Date(Date.now() + 9 * 60 * 60 * 1000 + days * 24 * 60 * 60 * 1000).toISOString().slice(0, 10);
}

function params(name: string, extraHeaders: Record<string, string> = {}) {
  const headers: Record<string, string> = { ...extraHeaders };
  if (session) {
    headers.Authorization = `Bearer ${session.token}`;
  }
  return { headers, tags: { name } };
}

function json<T>(res: Response): T | null {
  try {
    return res.json() as T;
  } catch {
    return null;
  }
}

function get<T = unknown>(name: string, path: string, allowForbidden = false): T | null {
  // 403 を正しい応答として扱うときは、k6 がエラーに数えないようにする（エラー率の基準に入れない）
  const res = http.get(`${BASE_URL}${path}`, {
    ...params(name),
    ...(allowForbidden ? { responseCallback: http.expectedStatuses(200, 403) } : {}),
  });
  if (allowForbidden) {
    check(res, { [`${name} が 200 か 403`]: (r) => r.status === 200 || r.status === 403 });
  } else {
    check(res, { [`${name} が 200`]: (r) => r.status === 200 });
  }
  return res.status === 200 ? json(res) : null;
}

/** 鍵アカウント（テストデータでは番号が10の倍数の人）か */
function isPrivateUser(name: string): boolean {
  return parseInt(name.slice(4), 10) % 10 === 0;
}

function send<T = unknown>(
  method: string,
  name: string,
  path: string,
  body: string | null,
  expectedStatus: number,
  headers: Record<string, string> = {},
): T | null {
  const res = http.request(method, `${BASE_URL}${path}`, body, params(name, headers));
  check(res, { [`${name} が ${expectedStatus}`]: (r) => r.status === expectedStatus });
  return res.status === expectedStatus ? json(res) : null;
}

function sendJson<T = unknown>(method: string, name: string, path: string, body: unknown, expectedStatus: number): T | null {
  return send(method, name, path, JSON.stringify(body), expectedStatus, { 'Content-Type': 'application/json' });
}

// ---- ログイン・再発行 ----

/** VU の番号から、ログインするユーザーの番号を決める。3割はよく使う人、残りはほかの人 */
function userForVu(vu: number): number {
  const others = USERS - HEAVY_USERS;
  if (vu % 10 < 3 || others <= 0) return ((vu - 1) % HEAVY_USERS) + 1;
  return HEAVY_USERS + ((vu - 1) % others) + 1;
}

/** この VU のユーザーでログインする（1回目の呼び出しだけ）。トークンが古くなっていたら再発行する */
export function ensureLoggedIn(n?: number): void {
  if (session === null) {
    login(n ?? userForVu(__VU));
  } else if (Date.now() - session.issuedAt > REFRESH_AFTER_MS) {
    refresh();
  }
}

export function login(n: number): void {
  session = null;
  const res = http.post(
    `${BASE_URL}/api/auth/login`,
    JSON.stringify({ email: `${username(n)}@example.com`, password: PASSWORD }),
    { headers: { 'Content-Type': 'application/json' }, tags: { name: 'POST /api/auth/login' } },
  );
  const ok = check(res, { 'POST /api/auth/login が 200': (r) => r.status === 200 });
  if (!ok) {
    throw new Error(`ログインできません（${username(n)}、ステータス ${res.status}）`);
  }
  session = {
    n,
    username: username(n),
    token: res.json('accessToken') as string,
    issuedAt: Date.now(),
    latestWorkoutId: 0,
    workouts: [],
    exerciseIds: [],
  };
}

/** アクセストークンを再発行する。リフレッシュトークンは、ログインのときに k6 の VU ごとの Cookie に入っている（シナリオの options に noCookiesReset: true が必要） */
export function refresh(): void {
  const s = current();
  const res = http.post(`${BASE_URL}/api/auth/refresh`, null, { tags: { name: 'POST /api/auth/refresh' } });
  check(res, { 'POST /api/auth/refresh が 200': (r) => r.status === 200 });
  if (res.status === 200) {
    s.token = res.json('accessToken') as string;
    s.issuedAt = Date.now();
  }
}

// ---- 利用者の操作（「6.1 利用者の操作の割合」の1行ずつ） ----

function remember(page: Page<WorkoutCard> | null): void {
  if (page && Array.isArray(page.items) && page.items.length > 0) {
    const s = current();
    s.workouts = page.items;
    s.latestWorkoutId = Math.max(s.latestWorkoutId, ...page.items.map((w) => w.id));
  }
}

/** 見たことのある、ほかの人の記録から1つ選ぶ。なければ null */
function someOthersWorkoutId(): number | null {
  const others = current().workouts.filter((w) => !w.mine);
  return others.length > 0 ? pick(others).id : null;
}

/** 自分以外のユーザーを1人選ぶ。見たことのある記録の作者か、ランダムなユーザー。ときどき人気のある perf00002 */
function someOtherUsername(): string {
  const s = current();
  if (s.n !== POPULAR && Math.random() < 0.1) return username(POPULAR);
  const authors = s.workouts
    .map((w) => w.author?.username)
    .filter((u): u is string => u !== undefined && u !== s.username);
  if (authors.length > 0 && Math.random() < 0.5) return pick(authors);
  let n = randomInt(1, USERS);
  if (n === s.n) n = (n % USERS) + 1;
  return username(n);
}

/** タイムラインを見る（フォロー中か全体）。今週のひとことを読み、続きを1〜2ページ読む */
export function viewTimeline(tab: 'following' | 'all' = Math.random() < 0.6 ? 'following' : 'all'): void {
  const path = tab === 'all' ? '/api/timeline/all' : '/api/timeline';
  const name = `GET ${path}`;
  get('GET /api/stats/this-week', '/api/stats/this-week');
  let page = get<Page<WorkoutCard>>(name, path);
  remember(page);
  const more = randomInt(1, 2);
  for (let i = 0; i < more && page && page.hasNext && page.nextCursor; i++) {
    page = get<Page<WorkoutCard>>(name, `${path}?cursor=${encodeURIComponent(page.nextCursor)}`);
  }
}

/** 記録の詳細とコメントを見る */
export function viewWorkout(workoutId: number | null = someOthersWorkoutId()): void {
  if (workoutId === null) return viewTimeline();
  get('GET /api/workouts/{workoutId}', `/api/workouts/${workoutId}`);
  get('GET /api/workouts/{workoutId}/comments', `/api/workouts/${workoutId}/comments`);
}

/** 記録する：記録の作成の画面を開き（最近使った種目）、「前回の記録」から種目とセットを呼び出して、今日の記録として投稿する（画像なし） */
export function recordWorkout(): void {
  const s = current();
  get('GET /api/exercises/recent', '/api/exercises/recent');
  const mine = get<Page<WorkoutCard>>('GET /api/users/{username}/workouts', `/api/users/${s.username}/workouts`);
  if (!mine || mine.items.length === 0) return;
  const previous = get<Workout>('GET /api/workouts/{workoutId}', `/api/workouts/${mine.items[0].id}`);
  if (!previous || previous.exercises.length === 0) return;
  const data = {
    performedOn: tokyoDate(),
    body: `性能テストの記録（VU ${__VU}・${__ITER}）#筋トレ`,
    visibility: 'public',
    weightUnit: 'kg',
    distanceUnit: 'km',
    exercises: previous.exercises.map((e) => ({
      exerciseId: e.exerciseId,
      sets: e.sets.map((set) => ({
        weight: set.weightKg ?? undefined,
        reps: set.reps ?? undefined,
        durationSec: set.durationSec ?? undefined,
        distance: set.distanceKm ?? undefined,
      })),
    })),
  };
  // API は multipart/form-data しか受け付けないので、本文を自分で組み立てる（パート data に JSON）
  const boundary = `----k6${Date.now()}${__VU}`;
  const body =
    `--${boundary}\r\n` +
    'Content-Disposition: form-data; name="data"\r\n' +
    'Content-Type: application/json\r\n\r\n' +
    `${JSON.stringify(data)}\r\n` +
    `--${boundary}--\r\n`;
  send('POST', 'POST /api/workouts', '/api/workouts', body, 201, {
    'Content-Type': `multipart/form-data; boundary=${boundary}`,
  });
}

/** 集計を見る：週間・月間・カレンダー・ランニング・種目ごとの推移・体重の推移のどれか（期間を変えて） */
export function viewStats(kind: number = randomInt(0, 5)): void {
  const s = current();
  switch (kind) {
    case 0:
      get('GET /api/stats/weekly', `/api/stats/weekly?date=${tokyoDate(-7 * randomInt(0, 4))}`);
      return;
    case 1:
      get('GET /api/stats/monthly', `/api/stats/monthly?month=${tokyoDate(-31 * randomInt(0, 3)).slice(0, 7)}`);
      return;
    case 2:
      get('GET /api/stats/calendar', `/api/stats/calendar?month=${tokyoDate(-31 * randomInt(0, 3)).slice(0, 7)}`);
      return;
    case 3:
      get('GET /api/stats/running', `/api/stats/running?period=${pick(['week', 'month', 'year'])}`);
      return;
    case 4: {
      if (s.exerciseIds.length === 0) {
        const used = get<UsedExercise[]>('GET /api/stats/exercises', '/api/stats/exercises');
        s.exerciseIds = (used ?? []).map((u) => u.exercise.id);
      }
      if (s.exerciseIds.length > 0) {
        const id = pick(s.exerciseIds);
        get('GET /api/stats/exercises/{exerciseId}', `/api/stats/exercises/${id}?range=${pick(['3m', '1y', 'all'])}`);
      }
      return;
    }
    default:
      get('GET /api/body-records/trend', `/api/body-records/trend?range=${pick(['3m', '1y'])}`);
  }
}

/** 目標の一覧を見る（進行中か達成済み） */
export function viewGoals(): void {
  get('GET /api/goals', `/api/goals?status=${Math.random() < 0.8 ? 'active' : 'achieved'}`);
}

/** プロフィールを見る（記録の一覧と公開した目標、フォロー中かフォロワーの一覧） */
export function viewProfile(name: string = someOtherUsername()): void {
  get('GET /api/users/{username}', `/api/users/${name}`);
  remember(get<Page<WorkoutCard>>('GET /api/users/{username}/workouts', `/api/users/${name}/workouts`));
  get('GET /api/users/{username}/goals', `/api/users/${name}/goals`);
  // 鍵アカウントのフォロー一覧は、承認されたフォロワーにしか見せない（403。アプリの決まりどおり）
  const forbiddenOk = isPrivateUser(name);
  if (Math.random() < 0.5) {
    get('GET /api/users/{username}/followers', `/api/users/${name}/followers`, forbiddenOk);
  } else {
    get('GET /api/users/{username}/following', `/api/users/${name}/following`, forbiddenOk);
  }
}

/** ナイストレーニングを付ける・外す（method を省くと、見た記録に付けていれば外し、それ以外は付ける） */
export function toggleLike(workoutId: number | null = someOthersWorkoutId(), method?: Method): void {
  if (workoutId === null) return;
  if (method === undefined) {
    const workout = current().workouts.find((w) => w.id === workoutId);
    method = workout?.likedByMe ? 'DELETE' : 'POST';
  }
  send(method, `${method} /api/workouts/{workoutId}/likes`, `/api/workouts/${workoutId}/likes`, null, 200);
}

/** コメントする */
export function createComment(workoutId: number | null = someOthersWorkoutId()): void {
  if (workoutId === null) return;
  sendJson('POST', 'POST /api/workouts/{workoutId}/comments', `/api/workouts/${workoutId}/comments`,
    { body: `性能テストのコメント（VU ${__VU}・${__ITER}）` }, 201);
}

/** フォローする・外す */
export function toggleFollow(
  name: string = someOtherUsername(),
  method: Method = Math.random() < 0.5 ? 'POST' : 'DELETE',
): void {
  send(method, `${method} /api/users/{username}/follow`, `/api/users/${name}/follow`, null, 200);
}

// 検索の語。1〜2文字の短い語（当てはまる行が多い）を多めにする（計画書 5章）
const SEARCH_WORDS = ['胸', '脚の', '背中', 'ベンチプレス', '朝ラン', '調整', '筋肉痛', 'ジム'];
const SEARCH_TAGS = ['筋トレ', '胸の日', '脚の日', 'ランニング', 'fitlog'];

/** 検索する：ひとこと・ハッシュタグ・種目、またはユーザー */
export function search(kind: number = randomInt(0, 3)): void {
  const s = current();
  if (kind === 0) {
    get('GET /api/workouts/search', `/api/workouts/search?q=${encodeURIComponent(pick(SEARCH_WORDS))}`);
  } else if (kind === 1) {
    get('GET /api/workouts/search', `/api/workouts/search?tag=${encodeURIComponent(pick(SEARCH_TAGS))}`);
  } else if (kind === 2) {
    const id = s.exerciseIds.length > 0 ? pick(s.exerciseIds) : 1;
    get('GET /api/workouts/search', `/api/workouts/search?exerciseId=${id}`);
  } else {
    get('GET /api/users/search', `/api/users/search?q=${encodeURIComponent(pick(['perf', 'perf001', '性能', 'テスト 1']))}`);
  }
}

/** 通知を見て、表示した通知を既読にする */
export function viewNotifications(): void {
  const page = get<Page<Notification>>('GET /api/notifications', '/api/notifications');
  if (page && page.items.length > 0) {
    sendJson('POST', 'POST /api/notifications/read', '/api/notifications/read', { ids: page.items.map((n) => n.id) }, 204);
  }
}

/** 新しい投稿の数・未読の数を確かめる（画面を開いている全員が60秒ごとに呼ぶ） */
export function checkCounts(): void {
  const since = current().latestWorkoutId;
  get('GET /api/timeline/new-count', `/api/timeline/new-count?since=${since}`);
  get('GET /api/timeline/all/new-count', `/api/timeline/all/new-count?since=${since}`);
  get('GET /api/notifications/unread-count', '/api/notifications/unread-count');
}

/** 「6.1 利用者の操作の割合」に従って、操作を1つ選んで行う */
export function doRandomAction(): void {
  const r = Math.random() * 100;
  if (r < 25) return viewTimeline();
  if (r < 40) return viewWorkout();
  if (r < 50) return recordWorkout();
  if (r < 65) return viewStats();
  if (r < 70) return viewGoals();
  if (r < 80) return viewProfile();
  if (r < 90) {
    const a = Math.random();
    return a < 0.5 ? toggleLike() : a < 0.8 ? createComment() : toggleFollow();
  }
  if (r < 95) return search();
  return viewNotifications();
}

const COUNT_INTERVAL_MS = 60 * 1000;
let lastCountAt = 0;

/**
 * 利用者（VU）の1回分の動き。負荷・ストレス・耐久で共通に使う。
 *   - 最初にログインする（14分たったら再発行する）
 *   - 60秒ごとに、新しい投稿の数・未読の数を確かめる（最初の1回は、基準になる「一番新しい記録」を知るため先にタイムラインを見る）
 *   - 操作を1つ選んで行い、人が画面を読む時間（3〜10秒）だけ待つ
 */
export function userIteration(): void {
  ensureLoggedIn();
  if (Date.now() - lastCountAt >= COUNT_INTERVAL_MS) {
    if (lastCountAt === 0) viewTimeline('following');
    checkCounts();
    lastCountAt = Date.now();
  }
  doRandomAction();
  sleep(3 + Math.random() * 7);
}

// ---- 監視役（バックエンドの metrics を定期的に記録する） ----

// k6 の結果（CSV）に時刻つきで残し、perf/analyze.py で時間ごとの変化を見る
const heapUsedMb = new Gauge('backend_heap_used_mb');
const gcPauseTotalMs = new Gauge('backend_gc_pause_total_ms');
const processCpu = new Gauge('backend_process_cpu');
const hikariActive = new Gauge('backend_hikari_active');
const hikariPending = new Gauge('backend_hikari_pending');

function metricValue(path: string, statistic = 'VALUE'): number | null {
  const res = http.get(`${BASE_URL}/api/metrics/${path}`, params('GET /api/metrics/{name}'));
  if (res.status !== 200) return null;
  const measurements = json<{ measurements?: Measurement[] }>(res)?.measurements ?? [];
  const m = measurements.find((x) => x.statistic === statistic);
  return m ? m.value : null;
}

function record(gauge: Gauge, value: number | null, scale = 1): void {
  if (value !== null) gauge.add(value * scale);
}

/**
 * 監視役の1回分。専用のユーザー（一番最後の番号）でログインし、metrics を読んで記録する。
 * バックエンドを MANAGEMENT_ENDPOINTS_WEB_EXPOSURE_INCLUDE=health,metrics で起動していないと 404 になり、何も記録しない。
 * 監視役のリクエストは、合格の基準（thresholds）に入れない（シナリオで分けている）
 */
export function monitorIteration(intervalSeconds = 10): void {
  if (session === null) login(USERS);
  else if (Date.now() - session.issuedAt > REFRESH_AFTER_MS) refresh();
  record(heapUsedMb, metricValue('jvm.memory.used?tag=area:heap'), 1 / 1024 / 1024);
  record(gcPauseTotalMs, metricValue('jvm.gc.pause', 'TOTAL_TIME'), 1000);
  record(processCpu, metricValue('process.cpu.usage'));
  record(hikariActive, metricValue('hikaricp.connections.active'));
  record(hikariPending, metricValue('hikaricp.connections.pending'));
  sleep(intervalSeconds);
}

/** "10m"・"90s"・"1h" を分にする（切り上げ。監視役を同じ長さだけ動かすため） */
export function minutes(text: string): number {
  const m = /^(\d+)([smh])$/.exec(text);
  if (!m) throw new Error(`時間は 10m・90s・1h の形で書く（${text}）`);
  const n = parseInt(m[1], 10);
  return m[2] === 'h' ? n * 60 : m[2] === 'm' ? n : Math.ceil(n / 60);
}

/** 監視役のシナリオ（options.scenarios に足す）。test の長さに合わせて duration を渡す */
export function monitorScenario(duration: string) {
  return { executor: 'constant-vus', vus: 1, duration, exec: 'monitor' } as const;
}

// ---- 合格の基準（docs/performance-test-plan.md「1. 目的と合格の基準」） ----

/** k6 の thresholds の1つ（式だけか、途中で止めるかなどの設定つき） */
type Threshold = string | { threshold: string; abortOnFail?: boolean; delayAbortEval?: string };

/**
 * 合否を決める基準（全部の API をまとめて p95 < 500ms、エラー率 1% 未満）と、集計・推移の API ごとの p95 < 500ms。
 * ほかの API は、結果に API ごとの p95 を出すための式を付ける（合否に使わない。必ず通る「0以上」にしている）。
 * scenario を渡すと、そのシナリオのリクエストだけで判定する（監視役のリクエストを入れないため）。
 * perApi を省くと、集計・推移は overall と同じ基準で判定する
 */
export function thresholds(
  scenario?: string,
  overall: Threshold[] = ['p(95)<500'],
  failed: Threshold[] = ['rate<0.01'],
  perApi: Threshold[] = overall,
): Record<string, Threshold[]> {
  const filter = scenario ? `{scenario:${scenario}}` : '';
  const t: Record<string, Threshold[]> = {
    [`http_req_duration${filter}`]: overall,
    [`http_req_failed${filter}`]: failed,
  };
  for (const name of API_NAMES) {
    t[`http_req_duration{name:${name}}`] = STATS_API_NAMES.includes(name) ? perApi : ['p(95)>=0'];
  }
  return t;
}
