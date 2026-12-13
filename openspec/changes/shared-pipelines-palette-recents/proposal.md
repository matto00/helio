## Why

HEL-2077 shows a grantee's shared pipelines on the Pipelines page and in the side lists, but the command palette and
its recent visits still offer only owned pipelines, so a grantee cannot find or return to a shared pipeline from the
palette. The owner ruled on 2026-12-12 that both should include shared pipelines (ticket.md, "Owner ruling").

## What Changes

- Palette search lists the caller's shared pipelines alongside owned ones, each shared row subtitled "Shared" (the
  marker the palette already uses for shared dashboards and the phone picker uses for shared pipelines), with
  "Shared" in its accessible name.
- Visiting a shared pipeline is recorded in recent visits, and the palette's Recent section shows it marked "Shared".
- Every palette open re-reads the pipeline list from the server. Shared pipeline rows (search and recents) are shown
  only from that open's fresh read, never from a stored entry or an earlier read, so a revoked grant drops the
  pipeline from both places, including a visit recorded before the revoke; the stored entry is pruned.
- Selecting a shared pipeline opens `/pipelines/:id`, the view the side list opens. The palette offers no owner-only
  pipeline action to a grantee.

## Non-goals

- Any backend, schema or migration change: the list route already re-checks grants on every request (HEL-2077).
- Outputs of shared pipelines in palette search; shared sources (HEL-2092); onboarding and the Output picker, which
  stay owned-only.
- Any change to what a grantee may do on the pipeline detail page.

## Capabilities

### New Capabilities

### Modified Capabilities

- `pipeline-grantee-list`: the palette search and recent visits join the readers that include shared pipelines.

## Impact

- Frontend only: `features/commandPalette` (search, recents, route observer, prune listener, indexing on open),
  `features/pipelines/state` (a refresh read that does not disturb the list's loading status).
- Tests: jest for search, recents, prune and refresh; e2e for a viewer and an editor grantee, revoke, desktop and
  390 px, both themes.
