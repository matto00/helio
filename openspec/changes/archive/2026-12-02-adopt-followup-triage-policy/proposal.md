## Why

Follow-ups found during delivery are filed inconsistently: CONTRIBUTING.md tells agents to *propose* a split of an
over-long file instead of doing it, the ticket-creation command places tickets by area rather than by release impact,
and nothing says when a follow-up is too big for the current PR or when an untouched one should be closed. The owner set
five rules on 2026-12-02; agents only follow what they read.

## What Changes

- CONTRIBUTING.md (bound to executor/evaluator/auditor): new **Follow-ups** section stating the five rules; the
  ~400-line budget text now says split in the same PR (backlog owned by the file-length cleanup epic); the "spinoff
  tickets" line in AI Collaborators defers to the policy.
- CLAUDE.md (auto-loaded by every session, driver and orchestrator included): a short **Follow-ups** rule pointing to
  CONTRIBUTING.md, naming the standing "Helio — Platform Readiness" project.
- `.claude/commands/linear-create-ticket.md` (tracked; files follow-ups): placement ladder replaces area-based project
  choice for follow-ups.
- `.github/PULL_REQUEST_TEMPLATE.md`: Notes hint points at the policy.
- PR body: proposed upstream Concertino prompt change, and a proposed 14-day stale-close mechanism.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `backend-file-size-compliance`: one parenthetical in the apply-proposal test-suite requirement quoted the "must propose a split" sentence this change removes from CONTRIBUTING.md; it now says a change must split the file in the same PR.

## Non-goals

- Editing Concertino's rendered files or the Concertino repo; running `concertino sync`.
- Wiring any scheduled job, script or workflow that closes Linear issues.
- Touching Linear projects (already renamed by the driver).
- Splitting files already over the limit (the file-length cleanup epic's backlog).

## Impact

Docs and one spec delta only: CONTRIBUTING.md, CLAUDE.md, `.claude/commands/linear-create-ticket.md`, `.github/PULL_REQUEST_TEMPLATE.md`.
No code, schema, API or runtime change.
