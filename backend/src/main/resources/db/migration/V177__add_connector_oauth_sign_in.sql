-- HEL-2275: a REST Connector's owner signs in at a provider (OAuth 2.0 authorization code, openspec/changes/rest-oauth-authorization-code).
--
-- Additive only, no data DML and no change to an existing table, so the previous version runs beside it -- never edit this file once
-- applied. Tokens are NOT stored here: each is one envelope-encrypted `connector_credentials` row (`connector-oauth:refresh` /
-- `connector-oauth:access`) and `connector_oauth_grants` only points at them. A grant whose `access_credential_id` is NULL has ended: its
-- owner has to sign in again. `bound_to` is a hash of the addresses the sign-in was made for. Both tables ENABLE and FORCE row-level
-- security with an owner policy.
--
-- helio_privileged is granted its rights explicitly: default privileges should cover it, and a missing grant would only show in
-- production.
--
-- Rollback: drop both tables and delete the `connector-oauth:%` rows of connector_credentials.

CREATE TABLE connector_oauth_states (
  state         TEXT PRIMARY KEY,
  user_id       UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  connector_id  UUID NOT NULL REFERENCES connectors(id) ON DELETE CASCADE,
  bound_to      TEXT NOT NULL,
  code_verifier TEXT NOT NULL,
  expires_at    TIMESTAMPTZ NOT NULL
);

CREATE INDEX idx_connector_oauth_states_user_id ON connector_oauth_states (user_id);
CREATE INDEX idx_connector_oauth_states_connector_id ON connector_oauth_states (connector_id);

ALTER TABLE connector_oauth_states ENABLE ROW LEVEL SECURITY;
ALTER TABLE connector_oauth_states FORCE ROW LEVEL SECURITY;

CREATE POLICY connector_oauth_states_owner ON connector_oauth_states
  USING (user_id = current_setting('app.current_user_id')::uuid)
  WITH CHECK (user_id = current_setting('app.current_user_id')::uuid);

CREATE TABLE connector_oauth_grants (
  connector_id          UUID PRIMARY KEY REFERENCES connectors(id) ON DELETE CASCADE,
  user_id               UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  bound_to              TEXT NOT NULL,
  generation            UUID NOT NULL,
  refresh_credential_id UUID REFERENCES connector_credentials(id) ON DELETE SET NULL,
  access_credential_id  UUID REFERENCES connector_credentials(id) ON DELETE SET NULL,
  renew_at              TIMESTAMPTZ,
  expires_at            TIMESTAMPTZ,
  refresh_lease_id      UUID,
  refresh_lease_until   TIMESTAMPTZ,
  refused_at            TIMESTAMPTZ,
  refusal_renewed_at    TIMESTAMPTZ,
  signed_in_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
  created_at            TIMESTAMPTZ NOT NULL DEFAULT now(),
  updated_at            TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX idx_connector_oauth_grants_user_id ON connector_oauth_grants (user_id);
CREATE INDEX idx_connector_oauth_grants_refresh_credential ON connector_oauth_grants (refresh_credential_id);
CREATE INDEX idx_connector_oauth_grants_access_credential ON connector_oauth_grants (access_credential_id);

ALTER TABLE connector_oauth_grants ENABLE ROW LEVEL SECURITY;
ALTER TABLE connector_oauth_grants FORCE ROW LEVEL SECURITY;

CREATE POLICY connector_oauth_grants_owner ON connector_oauth_grants
  USING (user_id = current_setting('app.current_user_id')::uuid)
  WITH CHECK (user_id = current_setting('app.current_user_id')::uuid);

GRANT SELECT, INSERT, UPDATE, DELETE ON connector_oauth_states TO helio_privileged;
GRANT SELECT, INSERT, UPDATE, DELETE ON connector_oauth_grants TO helio_privileged;
