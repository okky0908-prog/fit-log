// API のデータの形（docs/api.md・docs/openapi.yaml）。画面が使うものだけを、手で書く。
// openapi.yaml からの型の自動生成（openapi-typescript）は見送った（docs/api.md「この文書と API 仕様書（OpenAPI）の分担」）

/** エラーの code（docs/api.md「エラー」。画面で見分けるものだけ。ほかの値も届くので string も受ける） */
export type ApiErrorCode =
  | 'VALIDATION_FAILED'
  | 'MALFORMED_REQUEST'
  | 'INVALID_TOKEN'
  | 'UNAUTHENTICATED'
  | 'INVALID_CREDENTIALS'
  | 'SESSION_EXPIRED'
  | 'ALREADY_REGISTERED'
  | 'ALREADY_VERIFIED'
  | 'TOO_MANY_LOGIN_ATTEMPTS'
  | 'TOO_MANY_EMAILS'
  | 'SERVICE_UNAVAILABLE'
  | 'SERVER_BUSY'
  | 'WORKOUT_NOT_FOUND'
  | 'EXERCISE_NOT_FOUND'
  | 'EXERCISE_NAME_TAKEN'
  | 'EXERCISE_LIMIT_EXCEEDED'
  | 'EXERCISE_IN_USE'
  | 'FORBIDDEN'
  | 'USER_NOT_FOUND'
  | 'CANNOT_FOLLOW_SELF'
  | 'PRIVATE_ACCOUNT'
  | 'COMMENT_NOT_FOUND'
  | 'BODY_RECORD_NOT_FOUND'
  | 'BODY_RECORD_REQUIRED'
  | 'GOAL_NOT_FOUND'
  | 'GOAL_LIMIT_EXCEEDED'
  | (string & {})

/** 項目ごとのエラー（入力チェック・登録済み） */
export interface FieldErrorBody {
  field: string
  message: string
}

/** エラーのレスポンス（docs/api.md「エラー」） */
export interface ApiErrorBody {
  status: number
  code: ApiErrorCode
  message: string
  errors: FieldErrorBody[]
}

/** ログイン中のユーザー（A-03） */
export interface Me {
  username: string
  displayName: string
  iconUrl: string | null
  bio: string | null
  email: string
  emailVerified: boolean
  isPrivate: boolean
  weightUnit: 'kg' | 'lb'
  distanceUnit: 'km' | 'mi'
}

/** 新規登録・ログイン・再発行のレスポンス（A-01・A-02・A-04） */
export interface AuthResponse {
  accessToken: string
  user: Me
}

export interface SignupInput {
  username: string
  displayName: string
  email: string
  password: string
}

export interface LoginInput {
  email: string
  password: string
}

/** A-06 のレスポンス。verified：新規登録の確認、email_changed：メールアドレスの変更の確認 */
export interface VerifyEmailResult {
  result: 'verified' | 'email_changed'
  email: string
}

/** 記録方式（docs/features.md「種目」） */
export type RecordType = 'weight_reps' | 'reps' | 'time_distance'

export type Visibility = 'public' | 'followers' | 'private'

/** セット（kg・km・秒） */
export interface WorkoutSet {
  weightKg: number | null
  reps: number | null
  durationSec: number | null
  distanceKm: number | null
  /** 自己ベストを出したセットか（S-12 の 🏆） */
  personalBest: boolean
}

export interface WorkoutExercise {
  exerciseId: number
  name: string
  bodyPart: string
  recordType: RecordType
  isRunning: boolean
  /** その記録で、その種目の自己ベストを更新したか */
  personalBest: boolean
  sets: WorkoutSet[]
}

export interface WorkoutImage {
  id: number
  /** 署名付き URL（期限つき。画面は保存しない） */
  url: string
  sortOrder: number
}

/** 記録の詳細（docs/api.md「Workout」。A-20〜A-22） */
export interface Workout {
  id: number
  author: { username: string; displayName: string; iconUrl: string | null; isPrivate: boolean }
  performedOn: string
  createdAt: string
  editedAt: string | null
  body: string
  durationMin: number | null
  visibility: Visibility
  exercises: WorkoutExercise[]
  images: WorkoutImage[]
  likeCount: number
  likedByMe: boolean
  commentCount: number
  mine: boolean
}

/** 一覧の種目の要約（docs/api.md「WorkoutCard」）。記録方式で使わない項目は null */
export interface ExerciseSummary {
  exerciseId: number
  name: string
  recordType: RecordType
  personalBest: boolean
  setCount: number
  /** 全セットが同じ値か（時間・距離は null） */
  uniform: boolean | null
  /** 重量 × 回数：全セットが同じならその値、違えば最大のセットの値 */
  weightKg: number | null
  /** 重量 × 回数：weightKg と同じセットの回数。回数のみ：全セットが同じときの回数 */
  reps: number | null
  /** 回数のみで、値が違うときの合計 */
  totalReps: number | null
  /** 時間・距離：時間（2セット以上なら合計） */
  durationSec: number | null
  /** 時間・距離：距離（2セット以上なら合計）。距離がなければ null */
  distanceKm: number | null
  /** 1セットで距離があるときだけ */
  paceSecPerKm: number | null
}

/** 記録の一覧の1件（docs/api.md「WorkoutCard」。A-50・A-51・A-81） */
export interface WorkoutCard {
  id: number
  author: UserSummary
  performedOn: string
  createdAt: string
  editedAt: string | null
  body: string
  visibility: Visibility
  /** 先頭5種目 */
  exerciseSummaries: ExerciseSummary[]
  /** 6種目目からの種目の数（「ほか N 種目」） */
  otherExerciseCount: number
  images: WorkoutImage[]
  likeCount: number
  likedByMe: boolean
  commentCount: number
  mine: boolean
}

/** ナイストレーニングの数と、自分が付けたか（A-63・A-64 の応答。Workout・WorkoutCard の同じ名前の項目） */
export interface LikeState {
  likeCount: number
  likedByMe: boolean
}

/** 返信（docs/api.md「Comment」の replies の1件・A-65 の1件） */
export interface Reply {
  id: number
  author: UserSummary
  /** 返信先の人。退会していれば null（@xxx を出さない） */
  replyToUser: UserSummary | null
  body: string
  createdAt: string
  /** 自分が書いたか、自分の投稿への返信か（「削除」を出すか） */
  deletable: boolean
}

/** 返信でないコメント（docs/api.md「Comment」。A-60） */
export interface Comment {
  id: number
  author: UserSummary
  body: string
  createdAt: string
  deletable: boolean
  /** 返信（古い順に3件まで） */
  replies: Reply[]
  /** 返信の総数 */
  replyCount: number
  /** 4件目からを A-65 で取るカーソル。3件以下なら null */
  repliesNextCursor: string | null
}

/** A-61 の応答。comment は、コメントなら Comment の形、返信なら Reply の形 */
export interface PostedComment {
  comment: Comment | Reply
  /** 投稿後のコメント数（返信を含む） */
  commentCount: number
}

/** 種目（docs/api.md A-30・A-31） */
export interface Exercise {
  id: number
  name: string
  bodyPart: string
  recordType: RecordType
  isRunning: boolean
  /** 自分専用の種目か */
  custom: boolean
}

/** 投稿者・操作した人など（docs/api.md「UserSummary」） */
export interface UserSummary {
  username: string
  displayName: string
  iconUrl: string | null
  isPrivate: boolean
}

/** 自分から相手へのフォローの状態（A-70〜A-73・A-80） */
export type FollowStatus = 'none' | 'requested' | 'following'

/** ユーザー一覧の1人（A-72・A-73。UserSummary に、自己紹介・自分から見た状態・自分自身かを足したもの） */
export interface UserListItem extends UserSummary {
  bio: string | null
  followStatus: FollowStatus
  me: boolean
}

/** プロフィール（A-80） */
export interface Profile extends UserSummary {
  bio: string | null
  followingCount: number
  followerCount: number
  me: boolean
  followStatus: FollowStatus
  /** 記録・公開した目標・フォロー一覧を見られるか（本人・鍵アカウントでない・承認済みのフォロワー） */
  canViewRecords: boolean
}

export type NotificationType =
  | 'like'
  | 'comment'
  | 'reply'
  | 'follow'
  | 'follow_request'
  | 'follow_accepted'
  | 'goal_achieved'
  | 'goal_cheer'

/** 通知（docs/api.md「Notification」。A-120）。文言は画面が type から作る */
export interface NotificationItem {
  id: number
  type: NotificationType
  createdAt: string
  read: boolean
  /** 操作した人。目標の達成は null */
  actor: UserSummary | null
  /** 対象の投稿。bodyExcerpt は先頭の30文字（超えたら「…」） */
  workout: { id: number; bodyExcerpt: string } | null
  comment: { id: number; bodyExcerpt: string } | null
  /** 対象の目標（目標の達成・応援）。achieved は達成済みか（くり返しの目標は false） */
  goal: { id: number; name: string; achieved: boolean } | null
}

/** 一覧の1ページ（docs/api.md「ページング」） */
export interface Page<T> {
  items: T[]
  nextCursor: string | null
  hasNext: boolean
}

/** A-121 未読の数 */
export interface UnreadCount {
  unreadCount: number
  followRequestCount: number
}

/** A-24 記録の消費カロリー（本人だけ）。体重の記録がなければ status が no_body_record で、数値の項目は null */
export interface WorkoutCalories {
  status: 'ok' | 'no_body_record'
  totalKcal: number | null
  aerobicKcal: number | null
  strengthKcal: number | null
  /** 筋トレの部分を計算したか（トレーニング時間がない・筋トレの種目がない記録は false） */
  strengthIncluded: boolean | null
  bodyWeightRecordedOn: string | null
}

/** 集計の期間の値（A-90・A-91。kg・km・秒）。消費カロリーは計算できた記録の合計（なければ null）と、除いた記録の数 */
export interface StatsSummary {
  trainingDays: number
  totalVolumeKg: number
  totalDurationSec: number
  totalDistanceKm: number
  caloriesKcal: number | null
  caloriesExcludedWorkoutCount: number
}

/** 部位別のセット数（多い順） */
export interface BodyPartCount {
  bodyPart: string
  setCount: number
}

/** A-90 週間の集計 */
export interface WeeklyStats {
  from: string
  to: string
  summary: StatsSummary
  previous: StatsSummary
  /** 月曜から7日分（記録のない日も 0） */
  daily: { date: string; volumeKg: number; durationSec: number }[]
  bodyParts: BodyPartCount[]
}

/** A-91 月間の集計 */
export interface MonthlyStats {
  from: string
  to: string
  summary: StatsSummary
  previous: StatsSummary
  /** その月に含まれる週（月曜の日付）。月をまたぐ週は、その月の日だけを数える */
  weekly: {
    weekStart: string
    volumeKg: number
    durationSec: number
    distanceKm: number
    trainingDays: number
  }[]
  bodyParts: BodyPartCount[]
}

/** A-92 カレンダー（記録がある日） */
export interface CalendarDates {
  month: string
  dates: string[]
}

/** A-94 ランニングの集計値。平均ペースは、距離のある記録がなければ null */
export interface RunningSummary {
  distanceKm: number
  durationSec: number
  runCount: number
  avgPaceSecPerKm: number | null
}

/** A-94 のベスト記録（最速ペース・最長距離）の1回 */
export interface BestRun {
  workoutId: number
  performedOn: string
  distanceKm: number
  durationSec: number
  paceSecPerKm: number | null
}

/** A-94 ランニングの集計（週間・月間・年間） */
export interface RunningStats {
  from: string
  to: string
  summary: RunningSummary
  previous: RunningSummary
  /** 1km 以上の記録のうち、ペースが一番速い1回。なければ null */
  bestPace: BestRun | null
  /** 距離が一番長い1回。なければ null */
  longestRun: BestRun | null
  /** 年間のときだけ、1〜12月の走行距離（記録のない月も 0）。それ以外は空 */
  monthly: { month: string; distanceKm: number }[]
}

/** A-95 自分が記録した種目（部位の順） */
export interface UsedExercise {
  exercise: Exercise
  lastPerformedOn: string
}

/** A-96 の期間 */
export type TrendRange = '3m' | '1y' | 'all'

/** A-96 の実施日ごとの点。記録方式で使わない値は null */
export interface TrendPoint {
  date: string
  /** その日の一番よい値を出した記録 */
  workoutId: number
  maxWeightKg: number | null
  maxE1rmKg: number | null
  maxWeightReps: number | null
  totalReps: number | null
  maxReps: number | null
  totalDurationSec: number | null
  totalDistanceKm: number | null
  paceSecPerKm: number | null
}

/** A-96 種目ごとの推移 */
export interface ExerciseTrend {
  exercise: Exercise
  /** 全期間の自己ベスト。重量 × 回数の種目でなければ・なければ null */
  personalBest: { weightKg: number; performedOn: string; workoutId: number } | null
  /** 全期間の推定 1RM の最高。重量 × 回数の種目でなければ・なければ null */
  bestE1rm: { e1rmKg: number; performedOn: string; workoutId: number } | null
  /** 実施日の古い順 */
  points: TrendPoint[]
}

/** A-100・A-101 体重の記録（本人だけが見られる） */
export interface BodyRecord {
  recordedOn: string
  weightKg: number
  /** 体脂肪率（%）。なければ null */
  bodyFatPct: number | null
}

/** A-100 の入力 */
export interface BodyRecordInput {
  weight: number
  weightUnit: 'kg' | 'lb'
  bodyFatPct: number | null
}

/** A-103 の期間 */
export type BodyRange = '3m' | '1y'

/** A-103 体重・体脂肪率の推移（日付の古い順） */
export interface BodyTrend {
  points: { date: string; weightKg: number; bodyFatPct: number | null }[]
}

/** 目標の種類（頻度・量・重量・体重） */
export type GoalType = 'frequency' | 'volume' | 'weight' | 'body_weight'

/** A-110〜A-113 自分の目標（docs/api.md「Goal」）。目標値・今の値は保存した単位（日数・kg・分・km） */
export interface Goal {
  id: number
  goalType: GoalType
  name: string
  period: 'week' | 'month' | null
  metric: 'volume' | 'duration' | 'distance' | null
  targetValue: number
  exercise: { id: number; name: string } | null
  bodyPart: string | null
  startedOn: string
  deadline: string | null
  achievedOn: string | null
  expired: boolean
  visibility: Visibility
  cheerCount: number
  progress: {
    /** くり返しの目標の、今の週（月）の初日。それ以外は null */
    periodStart: string | null
    /** 今の値。体重の記録がなくなった体重の目標は null */
    current: number | null
    /** 0〜100 の整数 */
    rate: number
  }
  /** くり返しの目標の「これまで：達成 6週 / 8週」。それ以外は null */
  history: { achievedPeriods: number; totalPeriods: number } | null
  /** 体重の目標の開始時と今の体重。それ以外・記録がないときは null */
  bodyWeight: { startKg: number; startRecordedOn: string; currentKg: number } | null
}

/**
 * A-84 他人（自分）の公開した目標（docs/api.md「PublicGoal」）。もとになった記録の値・履歴・体重は入らない
 */
export interface PublicGoal {
  id: number
  goalType: GoalType
  name: string
  period: 'week' | 'month' | null
  metric: 'volume' | 'duration' | 'distance' | null
  targetValue: number
  deadline: string | null
  achievedOn: string | null
  /** 0〜100 の整数 */
  rate: number
  cheerCount: number
  cheeredByMe: boolean
}

/** A-116・A-117 応援したあとの状態 */
export interface CheerState {
  cheerCount: number
  cheeredByMe: boolean
}

/** A-41〜A-43 テンプレート1件（docs/api.md「Template」）。セットの値は kg・km・秒 */
export interface Template {
  id: number
  name: string
  createdAt: string
  updatedAt: string
  exercises: {
    exerciseId: number
    name: string
    bodyPart: string
    recordType: RecordType
    isRunning: boolean
    sets: {
      weightKg: number | null
      reps: number | null
      durationSec: number | null
      distanceKm: number | null
    }[]
  }[]
}

/** A-40 テンプレート一覧の1件（docs/api.md「TemplateSummary」） */
export interface TemplateSummary {
  id: number
  name: string
  updatedAt: string
  /** 種目の名前（並び順のとおり） */
  exerciseNames: string[]
  /** 0 なら「種目がありません」と出し、使えなくする */
  exerciseCount: number
}

/** A-97 今週のひとこと（ホーム） */
export interface ThisWeek {
  /** 今週（日本時間の月〜日）の、記録した日の数 */
  trainingDays: number
  /** 毎週の頻度の目標のうち最初に作ったもの。rate は 0〜100 の整数。なければ null */
  frequencyGoal: { goalId: number; name: string; targetValue: number; rate: number } | null
}

/** A-115 くり返しの目標の達成の履歴 */
export interface GoalAchievements {
  /** 達成した期間（新しい順） */
  achievements: { periodStart: string; achievedOn: string }[]
  totalPeriods: number
}

/** A-111・A-113 のリクエスト。目標値の単位は、重量・体重・総挙上量は weightUnit、距離は distanceUnit、有酸素の時間は分、頻度は日数 */
export interface GoalInput {
  goalType: GoalType
  name: string
  period: 'week' | 'month' | null
  metric: 'volume' | 'duration' | 'distance' | null
  targetValue: number
  weightUnit: 'kg' | 'lb'
  distanceUnit: 'km' | 'mi'
  exerciseId: number | null
  bodyPart: string | null
  deadline: string | null
  visibility: Visibility
}

/**
 * 画面で起きたエラーの報告（A-130）。長さの上限は文言 1000・スタックトレース 8000・パス 200 文字
 * - kind：render（画面の表示中）・error（捕まえ損ねた例外）・unhandledrejection（捕まえ損ねた Promise の失敗）
 * - path：エラーが起きた画面のパス（URL の検索条件は含めない）
 */
export interface ClientErrorReport {
  kind: 'render' | 'error' | 'unhandledrejection'
  message: string
  stack: string | null
  path: string
}
