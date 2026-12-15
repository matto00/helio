## MODIFIED Requirements

### Requirement: A proposed patch set carries a server-minted proposalId

A patch set returned by refinement (`POST /api/refinements` and its continuation turns) and by the assistant's `propose_patch_set` tool
SHALL carry an optional top-level `proposalId`: a fresh UUID minted by the server for that proposal and stored with it
(refinement: the stored working patch set; assistant: the persisted `propose_patch_set` tool result, which the review
hand-off reads in place of any model-written value), so re-opening the same proposal (the refinement dialog, a reloaded
assistant conversation) yields the same id. A `proposalId` supplied by the model SHALL be discarded and replaced, and
SHALL never cause `propose_patch_set` to fail. The patch-set schema SHALL accept `proposalId` as an
optional string; a patch set without it SHALL remain valid.

#### Scenario: Refinement and the assistant mint a proposalId
- **WHEN** refinement returns a patch set, or the assistant's `propose_patch_set` captures one
- **THEN** that patch set carries a UUID `proposalId`, and the stored copy carries the same id

#### Scenario: The assistant hand-off uses the server-minted id after a reload
- **WHEN** an assistant conversation whose `propose_patch_set` call wrote its own `proposalId` is reloaded and its
  proposal is handed off to the review page
- **THEN** the handed-off patch set carries the server-minted `proposalId` from the stored tool result

#### Scenario: A model-supplied proposalId is replaced
- **WHEN** the model emits a patch set that already contains a `proposalId`
- **THEN** the returned patch set carries a different, server-minted `proposalId`

### Requirement: Review page shows an already-applied proposal as final

The patch-set review page SHALL keep a patch set's `proposalId` when it stamps fingerprints and applies, and on a 409
`PATCH_SET_ALREADY_APPLIED` SHALL show that the proposal was already applied, with no apply or re-preview action that
could submit it again.

#### Scenario: Re-entering an applied proposal
- **WHEN** a user re-enters an already-applied proposal from the refinement dialog or the assistant hand-off and accepts
- **THEN** the page states the proposal was already applied and offers no further apply

