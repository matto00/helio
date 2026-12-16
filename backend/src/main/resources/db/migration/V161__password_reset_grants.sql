-- HEL-1716: password reset by email. No table or column changes (email_link_tokens already allows purpose 'reset_password', V160).
--
-- The reset transaction runs on the privileged pool (DbContext.withSystemContext: the caller has no session) and, in ONE
-- transaction, writes users.password_hash, spends email_link_tokens, deletes user_sessions and mfa_login_challenges, and clears a
-- login_attempts row (it reads user_mfa to decide), and deletes the user's api_tokens (D6). V38's default privileges should already cover all of these; a missing grant
-- only shows in production (HEL-974: a superuser fixture hides it), so each one is granted explicitly. GRANT is idempotent.
--
-- Additive only -- never edit this file once applied.

GRANT SELECT, UPDATE ON users TO helio_privileged;
GRANT SELECT, DELETE ON user_sessions TO helio_privileged;
GRANT SELECT, DELETE ON mfa_login_challenges TO helio_privileged;
GRANT SELECT ON user_mfa TO helio_privileged;
GRANT SELECT, DELETE ON login_attempts TO helio_privileged;
GRANT SELECT, INSERT, UPDATE, DELETE ON email_link_tokens TO helio_privileged;
-- D6 (owner ruling 2026-12-16): the same transaction deletes every access token of the user and counts their refresh families.
-- The family rows themselves go through V147's ON DELETE CASCADE and pipeline_runs.triggered_by_token_id through V74's ON DELETE
-- SET NULL; both are referential-integrity actions run as the table owner, so helio_privileged needs no right on pipeline_runs.
GRANT SELECT, DELETE ON api_tokens TO helio_privileged;
GRANT SELECT ON mcp_refresh_families TO helio_privileged;
