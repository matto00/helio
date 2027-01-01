-- HEL-517: the in-app alert inbox (openspec/changes/alert-inbox-live-message D1).
--
-- One row per alert event that was delivered to the inbox: when it arrived, and when its owner read, dismissed or was shown a
-- message about it. A table of its own, so reading or dismissing cannot touch the alert's firing state. Additive only, no data
-- DML: events stored before this migration get no entry, so nobody meets a flood after the release. The previous version runs
-- beside it -- never edit this file once applied. RLS is ENABLEd and FORCEd with an owner policy.
--
-- helio_privileged (the alert engine writes with it) is granted its rights explicitly: default privileges should cover it, and a
-- missing grant would only show in production.
--
-- Rollback: drop the table.

CREATE TABLE alert_inbox_entries (
  alert_event_id TEXT PRIMARY KEY REFERENCES alert_events(id) ON DELETE CASCADE,
  owner_id       UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  delivered_at   TIMESTAMPTZ NOT NULL,
  read_at        TIMESTAMPTZ,
  dismissed_at   TIMESTAMPTZ,
  announced_at   TIMESTAMPTZ
);

-- The unread count, read often.
CREATE INDEX idx_alert_inbox_entries_unread ON alert_inbox_entries (owner_id, delivered_at, announced_at)
  WHERE read_at IS NULL AND dismissed_at IS NULL;

-- The list, newest delivered first.
CREATE INDEX idx_alert_inbox_entries_list ON alert_inbox_entries (owner_id, delivered_at DESC, alert_event_id DESC)
  WHERE dismissed_at IS NULL;

ALTER TABLE alert_inbox_entries ENABLE ROW LEVEL SECURITY;
ALTER TABLE alert_inbox_entries FORCE ROW LEVEL SECURITY;

CREATE POLICY alert_inbox_entries_owner ON alert_inbox_entries
  USING (owner_id = current_setting('app.current_user_id')::uuid)
  WITH CHECK (owner_id = current_setting('app.current_user_id')::uuid);

GRANT SELECT, INSERT, UPDATE, DELETE ON alert_inbox_entries TO helio_privileged;
