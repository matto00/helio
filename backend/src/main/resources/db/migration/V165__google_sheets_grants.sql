-- HEL-492: a user's read-only Google Sheets grant (openspec/changes/google-sheets-oauth-grant).
--
-- Tokens are NOT stored here. Each token is one envelope-encrypted `connector_credentials` row (V92), named
-- `google-sheets:refresh` / `google-sheets:access`; `google_sheets_grants` only points at them.
--
-- `google_sheets_grant_states` holds the single-use, user-bound OAuth state of a consent flow. Unlike `oauth_states` (V105,
-- deny-all, unauthenticated login) the user is known when the flow starts, so both tables are plain owner tables read and
-- written under DbContext.withUserContext.
--
-- Both policies carry USING and WITH CHECK on the owner column, and RLS is ENABLED and FORCED (the app role owns the tables
-- in production). There is no data DML here, so the Flyway role question of V105's trap does not arise.
--
-- Additive only -- never edit this file once applied.

CREATE TABLE google_sheets_grant_states (
  state         TEXT PRIMARY KEY,
  user_id       UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  code_verifier TEXT NOT NULL,
  expires_at    TIMESTAMPTZ NOT NULL
);

-- Covers the owner policy predicate and the per-user prune of expired states.
CREATE INDEX idx_google_sheets_grant_states_user_id ON google_sheets_grant_states (user_id);

ALTER TABLE google_sheets_grant_states ENABLE ROW LEVEL SECURITY;
ALTER TABLE google_sheets_grant_states FORCE ROW LEVEL SECURITY;

CREATE POLICY google_sheets_grant_states_owner ON google_sheets_grant_states
  USING (user_id = current_setting('app.current_user_id')::uuid)
  WITH CHECK (user_id = current_setting('app.current_user_id')::uuid);

-- One grant per user (the primary key also settles two simultaneous first grants). Deleting the refresh credential removes
-- the grant (a grant without its refresh token is meaningless); deleting the access credential only clears the pointer.
CREATE TABLE google_sheets_grants (
  user_id               UUID PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
  refresh_credential_id UUID NOT NULL REFERENCES connector_credentials(id) ON DELETE CASCADE,
  access_credential_id  UUID REFERENCES connector_credentials(id) ON DELETE SET NULL,
  access_expires_at     TIMESTAMPTZ,
  scopes                TEXT NOT NULL,
  created_at            TIMESTAMPTZ NOT NULL DEFAULT now(),
  updated_at            TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- Referential-action lookups when a credential row is deleted.
CREATE INDEX idx_google_sheets_grants_refresh_credential ON google_sheets_grants (refresh_credential_id);
CREATE INDEX idx_google_sheets_grants_access_credential ON google_sheets_grants (access_credential_id);

ALTER TABLE google_sheets_grants ENABLE ROW LEVEL SECURITY;
ALTER TABLE google_sheets_grants FORCE ROW LEVEL SECURITY;

CREATE POLICY google_sheets_grants_owner ON google_sheets_grants
  USING (user_id = current_setting('app.current_user_id')::uuid)
  WITH CHECK (user_id = current_setting('app.current_user_id')::uuid);
