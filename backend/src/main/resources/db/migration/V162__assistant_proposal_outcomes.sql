-- HEL-2043: the recorded outcome of an assistant proposal (apply / reject), one row per proposal tool_use in a
-- conversation. A separate table (not a synthetic turn in the transcript blob): the blob is read-modify-written
-- outside any transaction, so two tabs could both "claim"; this row's PRIMARY KEY is the exactly-once claim.
-- FORCE ROW LEVEL SECURITY with an owner policy (proven in a NOBYPASSRLS session by AssistantProposalOutcomeRlsSpec).
-- Rollback = DROP TABLE assistant_proposal_outcomes; nothing else is touched.

CREATE TABLE assistant_proposal_outcomes (
    conversation_id TEXT        NOT NULL REFERENCES assistant_conversations(id) ON DELETE CASCADE,
    owner_id        UUID        NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    tool_use_id     TEXT        NOT NULL,
    kind            TEXT        NOT NULL CHECK (kind IN ('dashboard', 'pipeline', 'combined', 'patch')),
    status          TEXT        NOT NULL CHECK (status IN ('applying', 'applied', 'rejected', 'failed')),
    retryable       BOOLEAN     NOT NULL DEFAULT FALSE,
    reason          TEXT        NULL,
    links           JSONB       NOT NULL DEFAULT '[]'::jsonb,
    notes           JSONB       NOT NULL DEFAULT '[]'::jsonb,
    application_id  TEXT        NULL,
    attempts        INT         NOT NULL DEFAULT 1,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    PRIMARY KEY (conversation_id, tool_use_id)
);

CREATE INDEX assistant_proposal_outcomes_owner_idx ON assistant_proposal_outcomes (owner_id);

ALTER TABLE assistant_proposal_outcomes ENABLE ROW LEVEL SECURITY;
ALTER TABLE assistant_proposal_outcomes FORCE ROW LEVEL SECURITY;

CREATE POLICY assistant_proposal_outcomes_owner ON assistant_proposal_outcomes
  USING (owner_id = current_setting('app.current_user_id')::uuid)
  WITH CHECK (owner_id = current_setting('app.current_user_id')::uuid);
