# assistant-proposal-outcomes Specification

## Purpose
Reviewing, applying and rejecting an assistant proposal inside the conversation that produced it, and recording the
outcome on the conversation so it survives a refresh and is never applied twice.

## Requirements

### Requirement: Dashboard and patch-set proposals are reviewed in the conversation

The conversation view SHALL render a proposal card for each successful `propose_dashboard` and `propose_patch_set`
call, placed after the turn that made the call. Only the newest proposal in the transcript (of any kind) SHALL offer
actions. When the newest proposal is a dashboard or patch-set proposal and is undecided, its card SHALL show the
readable review summary inline with Apply and Reject, and an "Open full size" action that shows the same summary and
actions in a dialog over the conversation. Every older proposal SHALL read "Replaced by a later proposal", with its
recorded outcome if it has one, and offer no actions. The assistant SHALL NOT navigate to `/proposals/review` or
`/patch-sets/review`.

#### Scenario: A dashboard proposal is reviewed inline

- **WHEN** the newest proposal in a conversation is an undecided dashboard proposal
- **THEN** its card shows the dashboard name and its panels as readable text with Apply, Reject and
  "Open full size", and the page URL does not change

#### Scenario: A patch-set proposal is reviewed inline

- **WHEN** the newest proposal in a conversation is an undecided patch-set proposal
- **THEN** its card shows each edit as readable text from a fresh preview, with Apply, Reject and "Open full size"

#### Scenario: An older failed proposal is not actionable

- **WHEN** a dashboard proposal whose apply failed is followed by a newer proposal
- **THEN** the older card reads "Replaced by a later proposal" with its recorded reason and offers no actions

#### Scenario: The full-size view is opened from the conversation

- **WHEN** the person activates "Open full size" on an actionable card
- **THEN** a dialog shows the same summary with Apply and Reject, and closing it returns to the conversation

### Requirement: Applying records the outcome on the conversation exactly once

Apply SHALL be sent to `POST /api/assistant-conversations/:id/proposals/:toolUseId/apply` for any proposal kind. It
SHALL record an `applying` outcome before any write, and SHALL answer `409` with the current outcome, applying
nothing, when an outcome exists that is not a retryable failure. It SHALL answer `409` with code `PROPOSAL_REPLACED`,
recording nothing, when a later successful proposal exists in the conversation. On success it SHALL record `applied`
with links to the dashboards, pipelines and data sources the apply created or changed (and a note for each one it
deleted). On failure it SHALL record `failed` with the refusal's client-facing message, marked retryable only when
nothing was written. Only the person's click SHALL apply a proposal; no model tool applies one.

#### Scenario: Apply records applied with links

- **WHEN** the person applies a dashboard proposal and the apply succeeds
- **THEN** the outcome is `applied`, the card shows "Applied" with a link to the new dashboard, and the actions are
  gone

#### Scenario: A patch set links to what it changed

- **WHEN** a patch set that updates a panel and a pipeline step is applied
- **THEN** the outcome links the panel's dashboard and the step's pipeline

#### Scenario: Double click and a second tab apply once

- **WHEN** two apply requests for the same proposal overlap, from one tab or two
- **THEN** exactly one apply runs, and the other request answers `409` carrying the outcome

#### Scenario: A refusal before any write can be retried

- **WHEN** the apply is refused by its pre-write checks (for example a panel bound to an Output that does not exist)
- **THEN** the outcome is `failed` and retryable with the refusal's message, and Apply runs again on retry

#### Scenario: A failure after a write is final

- **WHEN** the apply fails after it created something (for example a panel create fails after the dashboard exists)
- **THEN** the outcome is `failed`, not retryable, its reason says it may have partly applied, and a retry answers
  `409` without creating anything

#### Scenario: A superseded proposal cannot be applied

- **WHEN** an apply arrives for a proposal that a later proposal in the same conversation replaced
- **THEN** the response is `409` with code `PROPOSAL_REPLACED` and nothing is recorded or applied

#### Scenario: A patch set that creates a pipeline links to it

- **WHEN** a patch set whose edits create a pipeline is applied
- **THEN** the outcome links the created pipeline

#### Scenario: A stale patch set records nothing and offers a re-preview

- **WHEN** a patch-set apply finds a target changed since the preview
- **THEN** the response is `409` with code `PATCH_SET_STALE` and the stale targets, nothing is recorded, the card shows
  the conflict banner with "Re-preview", and the next apply sends freshly previewed fingerprints

#### Scenario: A second tab sees the applied outcome, not a stale refusal

- **WHEN** a patch set has been applied and a second apply arrives with the fingerprints of the original preview
- **THEN** the response is `409` with the `applied` outcome, not `PATCH_SET_STALE`

#### Scenario: A patch set already applied elsewhere is final

- **WHEN** the patch set's proposal id was already applied by the caller
- **THEN** the outcome is `failed`, not retryable, with the already-applied message

#### Scenario: A patch set keeps its server-minted proposal id

- **WHEN** a patch-set proposal is applied with a different `proposalId` in the body
- **THEN** the apply uses the `proposalId` stored with the proposal's tool result

#### Scenario: Unknown or invalid proposals are refused

- **WHEN** the tool use id does not name a successful proposal in a conversation the caller owns, or the body is a
  different kind
- **THEN** the response is `404` (unknown, errored, or not the caller's) or `400` (wrong kind) and nothing is recorded

### Requirement: Rejecting records the outcome

Reject SHALL be sent to `POST /api/assistant-conversations/:id/proposals/:toolUseId/reject` and SHALL record
`rejected` when there is no outcome or the outcome is a retryable failure; a superseded proposal SHALL answer `409`
`PROPOSAL_REPLACED`; any other existing outcome SHALL answer `409` with it and change nothing. `rejected` is final.

#### Scenario: Rejecting a proposal

- **WHEN** the person rejects an undecided proposal
- **THEN** the outcome is `rejected`, nothing is created, and the card shows "Rejected" with no actions

#### Scenario: Reject after apply is refused

- **WHEN** a reject arrives for an applied proposal
- **THEN** the response is `409` with the applied outcome

### Requirement: The outcome survives a refresh and later messages

Every conversation response (create, read and converse) SHALL carry `proposalOutcomes`, one entry per recorded
outcome, and the card SHALL render from it. Sending another message SHALL NOT clear a recorded outcome. A card whose
outcome is `applying` SHALL poll until the outcome settles, for at most 300 seconds, then offer "Check again"; it SHALL
never re-send the apply. An outcome left `applying` for more than 30 minutes SHALL read as `interrupted`, which
refuses apply and reject; if that apply later finishes, its real outcome is recorded.

#### Scenario: Refresh after each outcome

- **WHEN** the page is reloaded after a proposal was applied, rejected or failed
- **THEN** the card shows the same outcome, links and reason as before the reload

#### Scenario: A message after an apply keeps the outcome

- **WHEN** the person applies a proposal and then sends another message
- **THEN** the card still reads "Applied" with its links

#### Scenario: Refresh mid-apply

- **WHEN** the conversation is read while the apply is still running
- **THEN** the outcome is `applying`, a second apply answers `409`, and the outcome settles when the apply finishes

#### Scenario: A request timeout does not re-send

- **WHEN** the apply request ends with no response or a timeout status
- **THEN** the card shows "Applying…" and polls; no second apply request is sent

#### Scenario: An abandoned apply reads as interrupted

- **WHEN** an outcome has been `applying` for more than 30 minutes
- **THEN** it reads as `interrupted` with a reason telling the person to check before asking again, and apply and
  reject answer `409`

### Requirement: Outcomes are private to the conversation's owner

Outcomes SHALL be stored under row-level security keyed to the owner, and SHALL be deleted with their conversation.

#### Scenario: Another user cannot read or write an outcome

- **WHEN** a different signed-in user requests apply, reject or the conversation of someone else's proposal
- **THEN** the response is `404` and no outcome is read or written

### Requirement: The dashboard review screen is not reachable in production

`/proposals/review` SHALL be registered only in development builds; in a production build a visit SHALL show the
not-found page.

#### Scenario: A production visit to the old review screen

- **WHEN** a signed-in user opens `/proposals/review` in a production build
- **THEN** the not-found page is shown
