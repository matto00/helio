-- HEL-1858: cap every existing Personal Access Token to the 365-day maximum lifetime
-- (ApiTokenService.MaxExpiryDays). A token with no expiry, or one expiring later than 365 days from now, gets
-- exactly now() + 365 days; a token already expiring sooner is untouched, and nothing is expired or deleted.
--
-- RLS: `api_tokens` has ENABLE + FORCE ROW LEVEL SECURITY with an owner-only policy that reads
-- current_setting('app.current_user_id') (V42). Flyway runs as the non-bypassing `helio` role (the table owner), so an
-- UPDATE under FORCE would update zero rows or raise a policy error. The NO FORCE ... FORCE bracket below lets the
-- table owner bypass its own policy for this one statement, the same way V117 does.
ALTER TABLE api_tokens NO FORCE ROW LEVEL SECURITY;

UPDATE api_tokens
SET expires_at = now() + interval '365 days'
WHERE expires_at IS NULL OR expires_at > now() + interval '365 days';

ALTER TABLE api_tokens FORCE ROW LEVEL SECURITY;
