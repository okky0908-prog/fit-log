-- パスワードの再設定用のトークン（docs/database.md「password_reset_tokens」）。
-- 発行から30分・1回だけ使える。申請のたびに行を足す（確認用のトークンと違い、1人に何行あってもよい）。
-- 再設定が済んだら、そのユーザーのまだ使っていないほかの行にも used_at を入れて、使えなくする
CREATE TABLE password_reset_tokens (
  id         BIGINT      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  user_id    BIGINT      NOT NULL REFERENCES users (id) ON DELETE CASCADE,
  -- トークンの SHA-256 のハッシュ。トークンそのものは保存しない
  token_hash CHAR(64)    NOT NULL,
  expires_at TIMESTAMPTZ NOT NULL,
  -- 使った日時。NULL ならまだ使っていない
  used_at    TIMESTAMPTZ,
  created_at TIMESTAMPTZ NOT NULL,
  CONSTRAINT uq_password_reset_tokens_token_hash UNIQUE (token_hash)
);

-- 再設定のあとに、そのユーザーのほかのトークンを使えなくする
CREATE INDEX idx_password_reset_tokens_user_id ON password_reset_tokens (user_id);
