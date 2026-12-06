// スモーク：1人で全部の操作を1回ずつ通す（docs/performance-test-plan.md「6.2 シナリオの種類」）。
// スクリプトとテストデータが正しく動くかの確認なので、ほかのシナリオの前に必ず流す。
// 速さは見ず、1つでも失敗したら（ステータスが期待と違ったら）k6 を失敗で終わらせる。
// 一番重い perf00001（全員をフォローしている・記録は3年分）で通す。

import * as api from './lib/api.ts';

export const options = {
  // k6 は既定で繰り返しのたびに Cookie を消す。リフレッシュトークンの Cookie を残すため、消さないようにする
  noCookiesReset: true,
  vus: 1,
  iterations: 1,
  thresholds: {
    checks: ['rate==1'],
    http_req_failed: ['rate==0'],
  },
};

export default function (): void {
  api.ensureLoggedIn(api.HEAVIEST);
  api.viewTimeline('following');
  api.viewTimeline('all');
  api.checkCounts();
  api.viewWorkout();
  // 集計・推移・体重の推移（すべての種類）
  for (let kind = 0; kind <= 5; kind++) api.viewStats(kind);
  api.viewGoals();
  // 人気のある perf00002 のプロフィールを見て、その記録にナイストレーニングを付けて外し、コメントする
  api.viewProfile(api.username(api.POPULAR));
  api.toggleLike(undefined, 'POST');
  api.toggleLike(undefined, 'DELETE');
  api.createComment();
  // フォローは、外してから付け直す（perf00001 は全員をフォローしているので、流したあとも同じ状態に戻る。
  // 鍵アカウント（番号が10の倍数）だと承認待ちになるので、そうでない人を選ぶ）
  const other = api.username(api.USERS - 1);
  api.toggleFollow(other, 'DELETE');
  api.toggleFollow(other, 'POST');
  // 検索（ひとこと・ハッシュタグ・種目・ユーザー）
  for (let kind = 0; kind <= 3; kind++) api.search(kind);
  api.viewNotifications();
  api.recordWorkout();
  api.refresh();
  api.checkCounts();
}
