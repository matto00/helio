-- HEL-1715: proof of email ownership.
--
-- 1. `users.email_verified_at`: when the account's address was verified. Google accounts are verified (Google reported the email
--    verified at sign-in, HEL-1856). Password accounts, new and existing, stay NULL: unverified. No tier is touched.
-- 2. `email_link_tokens`: single-use, purpose-scoped, hashed tokens delivered by email. Verification uses `verify_email`
--    (24 h); HEL-1716's password reset will use `reset_password` (1 h). `token_hash` is the sha256 hex of the raw token; the raw
--    value exists only in the email and the confirm request. `email` is the address the link was issued for, so a link
--    can never verify an address the account no longer holds.
--
-- Both writers (sign-up, confirm) run before or without a user identity, so like login_attempts (V152) there is NO ordinary-role
-- access: every access goes through DbContext.withSystemContext (the privileged BYPASSRLS pool) and the deny-all policy is the
-- only thing enforcing that. Explicit GRANT as V152 (prod-only grant incidents, HEL-974, are invisible to a superuser fixture).
--
-- Additive only -- never edit this file once applied.

ALTER TABLE users ADD COLUMN email_verified_at TIMESTAMPTZ;

UPDATE users SET email_verified_at = now() WHERE google_id IS NOT NULL;

CREATE TABLE email_link_tokens (
  token_hash    TEXT        PRIMARY KEY,
  user_id       UUID        NOT NULL REFERENCES users (id) ON DELETE CASCADE,
  purpose       TEXT        NOT NULL CHECK (purpose IN ('verify_email', 'reset_password')),
  email         TEXT        NOT NULL,
  created_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
  expires_at    TIMESTAMPTZ NOT NULL,
  consumed_at   TIMESTAMPTZ,
  superseded_at TIMESTAMPTZ
);

CREATE INDEX email_link_tokens_user_purpose_idx ON email_link_tokens (user_id, purpose, created_at);

ALTER TABLE email_link_tokens ENABLE ROW LEVEL SECURITY;
ALTER TABLE email_link_tokens FORCE ROW LEVEL SECURITY;

CREATE POLICY email_link_tokens_deny_all ON email_link_tokens
  USING (false);

GRANT SELECT, INSERT, UPDATE, DELETE ON email_link_tokens TO helio_privileged;
