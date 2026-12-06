-- HEL-499: email-keyed failed-login counter and temporary lockout (openspec/changes/auth-login-lockout), shared by every
-- backend instance so the lock holds across Cloud Run processes and deploys.
--
-- Rows are written by UNAUTHENTICATED requests (password login, MFA verify), before any user identity exists, and exist for
-- emails that have no account too (an unknown email locks exactly like a known one). Like `oauth_states` (V105) there is
-- therefore NO legitimate ordinary-role access: every access MUST go through `DbContext.withSystemContext` (the
-- `helio_privileged`, BYPASSRLS pool). The deny-all policy below is the only thing enforcing that boundary -- do not add an
-- ordinary-role policy to this table.
--
-- `email_key` is the sha256 hex of the normalized (trimmed, lower-cased) email, not the address: the table holds
-- attacker-supplied values for unknown accounts and the access-controlled audit store is the one place a raw email belongs.
-- This is obfuscation (a guessable email can be hashed and compared), not a protection claim.
--
-- Explicit GRANT, as V102/V105: this repo has had prod-only grant incidents (HEL-974) that superuser local/CI runs cannot
-- see. Unlike V105 this table is UPDATEd (charge, refund, window reset), so UPDATE is granted too.
--
-- Additive only -- never edit this file once applied (Flyway checksums the whole file, comments included).

CREATE TABLE login_attempts (
  email_key         TEXT        PRIMARY KEY,
  failure_count     INT         NOT NULL,
  window_started_at TIMESTAMPTZ NOT NULL,
  locked_until      TIMESTAMPTZ
);

ALTER TABLE login_attempts ENABLE ROW LEVEL SECURITY;
ALTER TABLE login_attempts FORCE ROW LEVEL SECURITY;

CREATE POLICY login_attempts_deny_all ON login_attempts
  USING (false);

GRANT SELECT, INSERT, UPDATE, DELETE ON login_attempts TO helio_privileged;
