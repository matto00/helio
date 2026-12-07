## Why

An editor's Output panel keeps serving live rows from that editor's pipeline after the dashboard owner revokes
the editor (Nov 24 security review). Output standing is checked only when a panel is written; every panel read
path loads the bound Output with an ACL-bypassing lookup, so the owner, viewers and share-link holders keep
seeing data whose creator no longer belongs on the dashboard. Owner ruling 2026-12-06: gate it at read time.

## What Changes

- One shared read-time check: a panel's bound Output is **live** only when its creator (`outputs.owner_id`)
  is the dashboard owner or holds an `editor` grant on the dashboard, **and** is the Output's pipeline owner or
  holds an `editor` grant on that pipeline. A public grant never counts.
- Every panel read path applies it: panel rows, filter-capabilities, distinct-values, output-meta, provenance,
  history, insight, the panel list (`dataAsOf`, orphaned controls), `/panel-status`, `/dashboard-changes` and
  the dashboard ask tools. A non-live Output serves no rows, metadata, history, insight or times.
- The panel list marks such a panel with a read-time `outputAccess: "removed"`. The web app shows it in place:
  "access removed" for the owner and editors (delete or rebind), the same with no rows for viewers, and a
  generic unavailable panel for share-link and public viewers. No user, owner or grant id is exposed.
- No migration, no backfill. A re-granted editor's panels are live again on the next read.
- Each route's existing 404/403 rules for the *caller* are unchanged.

## Capabilities

### New Capabilities
- `panel-output-creator-standing`: when a panel's bound Output may be served, on which read paths, and what a
  panel whose Output creator lost standing returns and shows.

### Modified Capabilities
(none: the existing route specs keep their caller rules; the new capability states the added condition.)

## Non-goals

- Changing who may *call* any route (caller ACLs stay as they are).
- Locking, detaching or deleting panels on revoke (option (b), declined by the owner).
- Write-time re-checks (HEL-1882, HEL-1889 already cover those).
- Form panels (their dataset read already runs in the form owner's context with an owner predicate).

## Impact

- Backend: a new standing check (repository query + small service), wired into `PublicPanelOutputResolver`,
  `PublicPanelRowsResolver`, `PublicPanelListResolver`, `DashboardPanelStatusService`,
  `DashboardChangesRepository`/service and the ask scope (`AskAccess`).
- Contract: `schemas/panels/panel.schema.json` gains the optional read-time `outputAccess`; seam test.
- Frontend: Output panel "access removed" / "unavailable" states.
