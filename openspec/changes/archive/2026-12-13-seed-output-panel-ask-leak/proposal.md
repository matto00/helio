## Why

The existence-leak table's two rows for `POST /api/dashboards/:id/panels/:panelId/ask` seed only a `text` panel. A text
panel resolves to the one not-found whether or not the dashboard access check runs, so both rows pass with the check
removed (HEL-2031 mutation M2). The leak table therefore does not guard this route's access check at all.

## What Changes

- The leak spec's seeding also creates an Output panel on the seeded dashboard that binds the seeded (live) Output.
- New leak-table rows probe the panel ask route through that Output panel (dashboard probed, panel probed), with an
  owner control proving the row reaches past the access check.
- The spec's `ApiRoutes` is built with no model client configured, so the owner control is a deterministic `503`
  regardless of the ambient environment.
- Red-first evidence: the unchanged spec passes under M2; the new rows fail under M2 and pass without it.

No production code changes.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

None (test-only; `skip_specs: true`).

## Impact

- `backend/src/test/scala/com/helio/api/http/ExistenceNotLeakedRows.scala` (rows)
- `backend/src/test/scala/com/helio/api/http/ExistenceNotLeakedRoutesSpec.scala` (seeding, target, `buildApi`)

## Non-goals

- Changing `AskAccess` or any route behaviour.
- Reworking `AskPanelScopeSpec`, which already catches M2.
- Removing the existing text-panel rows (kept; they still pin the non-Output-panel refusal shape).
