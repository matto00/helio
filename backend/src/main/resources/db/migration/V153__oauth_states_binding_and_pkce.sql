-- HEL-1857: bind each Google OAuth `state` to the browser that started the flow, and add PKCE.
-- (openspec/changes/bind-oauth-state-pkce)
--
-- `binding_hash` is the SHA-256 (hex) of a random nonce the start response sets in an HttpOnly cookie; the callback
-- consumes a state only when its request presents a cookie whose hash matches, so a callback link sent to a
-- different browser is refused. `code_verifier` is the PKCE verifier stored with the state and sent on the code
-- exchange. Neither value is the cookie itself: only the hash of the nonce is stored.
--
-- Both columns are NULLable on purpose (additive, rolling deploy): a row issued by an instance that predates this
-- migration has neither, and never satisfies the new consume predicate (`binding_hash = ?` is never true for NULL),
-- so such a sign-in is refused with the generic message and a retry succeeds. The table's RLS policy and the
-- helio_privileged grant of V105 are unchanged; the new RETURNING clause needs only the SELECT already granted there.
--
-- Additive only -- never edit this file once applied. The dev database is shared across worktrees and Flyway checksums
-- the whole file, comments included, so an edit after the fact is a boot failure for every other worktree.

ALTER TABLE oauth_states
  ADD COLUMN binding_hash  TEXT,
  ADD COLUMN code_verifier TEXT;
