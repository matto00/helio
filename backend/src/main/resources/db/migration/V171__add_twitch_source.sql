-- HEL-2257: the `twitch` source kind and a user's Twitch grant (openspec/changes/twitch-connector).
--
-- Additive only, no data DML -- never edit this file once applied. The source type list is V170's (HEL-604, `webhook`) plus `twitch`.
--
-- Tokens are NOT stored here: each is one envelope-encrypted `connector_credentials` row (`twitch:refresh` / `twitch:access`), and
-- `twitch_grants` only points at them. A grant whose `refresh_credential_id` is NULL needs a reconnect; the row and its login stay so that
-- later messages can say so. Both tables ENABLE and FORCE row-level security with an owner policy.
--
-- The background validation claim runs on the privileged pool, so helio_privileged is granted SELECT and UPDATE on `twitch_grants`
-- explicitly: default privileges should cover it, and a missing grant would only show in production.
--
-- Rollback: delete the `twitch` rows of data_sources, drop both tables, re-add V170's constraint.

ALTER TABLE data_sources DROP CONSTRAINT IF EXISTS data_sources_source_type_check;
ALTER TABLE data_sources ADD CONSTRAINT data_sources_source_type_check
  CHECK (source_type IN ('rest_api', 'csv', 'dataset', 'sql', 'text', 'pdf', 'image', 'bigquery', 'gcs', 's3', 'webhook', 'twitch'));

CREATE TABLE twitch_grant_states (
  state         TEXT PRIMARY KEY,
  user_id       UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  code_verifier TEXT NOT NULL,
  expires_at    TIMESTAMPTZ NOT NULL
);

CREATE INDEX idx_twitch_grant_states_user_id ON twitch_grant_states (user_id);

ALTER TABLE twitch_grant_states ENABLE ROW LEVEL SECURITY;
ALTER TABLE twitch_grant_states FORCE ROW LEVEL SECURITY;

CREATE POLICY twitch_grant_states_owner ON twitch_grant_states
  USING (user_id = current_setting('app.current_user_id')::uuid)
  WITH CHECK (user_id = current_setting('app.current_user_id')::uuid);

CREATE TABLE twitch_grants (
  user_id                  UUID PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
  twitch_user_id           TEXT NOT NULL,
  login                    TEXT NOT NULL,
  scopes                   TEXT NOT NULL,
  refresh_credential_id    UUID REFERENCES connector_credentials(id) ON DELETE SET NULL,
  access_credential_id     UUID REFERENCES connector_credentials(id) ON DELETE SET NULL,
  access_expires_at        TIMESTAMPTZ,
  last_validated_at        TIMESTAMPTZ,
  validation_attempted_at  TIMESTAMPTZ,
  validation_claim_id      UUID,
  validation_claimed_until TIMESTAMPTZ,
  refresh_lease_id         UUID,
  refresh_lease_until      TIMESTAMPTZ,
  created_at               TIMESTAMPTZ NOT NULL DEFAULT now(),
  updated_at               TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX idx_twitch_grants_refresh_credential ON twitch_grants (refresh_credential_id);
CREATE INDEX idx_twitch_grants_access_credential ON twitch_grants (access_credential_id);
CREATE INDEX idx_twitch_grants_validation_attempted ON twitch_grants (validation_attempted_at);

ALTER TABLE twitch_grants ENABLE ROW LEVEL SECURITY;
ALTER TABLE twitch_grants FORCE ROW LEVEL SECURITY;

CREATE POLICY twitch_grants_owner ON twitch_grants
  USING (user_id = current_setting('app.current_user_id')::uuid)
  WITH CHECK (user_id = current_setting('app.current_user_id')::uuid);

GRANT SELECT, UPDATE ON twitch_grants TO helio_privileged;
