-- HEL-562: account deletion. Additive only, no data DML.
--
-- `users.deletion_requested_at` is the mark every writer of a session, link or grant reads (`users` has no RLS, while the
-- job table does). `account_deletions` is the job: one per user, and it goes with the user row.
--
-- The table is ENABLE + FORCE RLS with a deny-all policy (as `email_link_tokens`, V160): only the BYPASSRLS
-- `helio_privileged` role reads or writes it.
--
-- `stored_object_deletions.owner_gone` marks a file of a deleted account: for such a row a copy in a derived table no longer
-- keeps the object (see StoredObjectDeletionService).

ALTER TABLE users ADD COLUMN deletion_requested_at TIMESTAMPTZ NULL;

CREATE TABLE account_deletions (
  id           UUID        PRIMARY KEY DEFAULT gen_random_uuid(),
  user_id      UUID        NOT NULL UNIQUE REFERENCES users (id) ON DELETE CASCADE,
  requested_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  attempts     INTEGER     NOT NULL DEFAULT 0,
  not_before   TIMESTAMPTZ NOT NULL,
  lease_id     UUID        NULL,
  lease_until  TIMESTAMPTZ NULL,
  last_step    TEXT        NULL
);

ALTER TABLE account_deletions ENABLE ROW LEVEL SECURITY;
ALTER TABLE account_deletions FORCE ROW LEVEL SECURITY;
CREATE POLICY account_deletions_deny_all ON account_deletions USING (false) WITH CHECK (false);

GRANT SELECT, INSERT, UPDATE, DELETE ON account_deletions TO helio_privileged;

ALTER TABLE stored_object_deletions ADD COLUMN owner_gone BOOLEAN NOT NULL DEFAULT false;
