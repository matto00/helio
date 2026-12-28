-- HEL-2271: the signing secret of a webhook source that belongs to a signing service (GitHub, Stripe).
--
-- Additive only, no data DML. The value is a `connector_credentials` row (V92: encrypted, re-wrapped on key rotation); this table only links it to
-- its source and holds the result of the last verified delivery. Deleting the credential removes the link; the application deletes the
-- credential before the source row goes (no trigger: one would run as the table owner under FORCE RLS with no user set, and fail a cascade).
-- A user's deletion cascades both.
--
-- Rollback: delete the `webhook:%` rows of connector_credentials, drop the table.

CREATE TABLE webhook_signing_secrets (
  data_source_id  text        PRIMARY KEY REFERENCES data_sources(id) ON DELETE CASCADE,
  credential_id   uuid        NOT NULL UNIQUE REFERENCES connector_credentials(id) ON DELETE CASCADE,
  created_at      timestamptz NOT NULL,
  last_used_at    timestamptz,
  last_result     text CHECK (last_result IN ('stored', 'setup_check', 'refused')),
  last_result_at  timestamptz,
  last_refusal    text,
  -- A delivery refused by the per-source limit is kept apart: the next stored one would overwrite it within seconds.
  last_limited_at timestamptz
);

ALTER TABLE webhook_signing_secrets ENABLE ROW LEVEL SECURITY;
ALTER TABLE webhook_signing_secrets FORCE ROW LEVEL SECURITY;
CREATE POLICY webhook_signing_secrets_owner ON webhook_signing_secrets
  USING (EXISTS (SELECT 1 FROM data_sources ds WHERE ds.id = webhook_signing_secrets.data_source_id
                 AND ds.owner_id = current_setting('app.current_user_id')::uuid))
  WITH CHECK (EXISTS (SELECT 1 FROM data_sources ds WHERE ds.id = webhook_signing_secrets.data_source_id
                      AND ds.owner_id = current_setting('app.current_user_id')::uuid));

GRANT SELECT, INSERT, UPDATE, DELETE ON webhook_signing_secrets TO helio_privileged;
-- The delivery lookup reads the encrypted value and the password reset deletes it, both on the privileged pool.
GRANT SELECT, DELETE ON connector_credentials TO helio_privileged;
