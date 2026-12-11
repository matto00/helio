## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed cold: ticket.md, proposal.md, design.md, tasks.md, specs/{resource-folders,app-shell-rail,dashboard-folders}/spec.md
(uncommitted in the worktree; HEAD 595f6804e064a347b4f156887bf319a86d96b84d = origin/main). The owner's scope rulings
(`one-run-all`, `full-side-lists`) are settled; I judged soundness within them.

### What I verified (with evidence)

- **Round-1 change requests 1, 3 and 4 are addressed.** The dashboard-folders delta now holds the base requirement
  text, with drag added, and its two base scenarios plus "Move a dashboard by drag" (diffed against
  `openspec/specs/dashboard-folders/spec.md`). The rule for sorting within groups is in D8 and the spec
  ("Sorting orders rows within each folder"), and tasks 3.1/4.1/5.1 test it. D2 and task 1.2 now name
  `RlsPolicyGuardSpec`'s `rlsTables`; `dashboard_folders` is at RlsPolicyGuardSpec.scala:121-123. The GRANT hedge is
  replaced with the V38 fact.
- **Migration number:** after `git fetch origin main`, a numeric sort of `git ls-tree origin/main .../db/migration/`
  ends at V157__panel_group_kind.sql. V158 is free.
- **No soft delete** on data_sources, pipelines or connectors (no `deleted_at`/archived column in any migration). The
  D1 item FKs `ON DELETE CASCADE` really do remove filings when an item is deleted. Pending connectors (V103) are
  ordinary `connectors` rows, so they can be filed like any other connector.
- **SortableTable lets the caller own `<tbody>`** (`shared/ui/SortableTable.tsx:55-67,105` renders `{children}` after
  `<thead>`), so D8's one-`<tbody>`-per-folder plan can be implemented without changing the shared table.
- **The app-shell-rail delta** rewrites the base requirement consistently (Recent/Scheduled replaced, "SHALL NOT list
  every item" removed). No other base spec names the Recent/Scheduled groups
  (`grep -rn "Recent group|Scheduled group|under Recent" openspec/specs`: only app-shell-rail:73-83).
  `ScheduledContextList` is used only by ContextListBody.tsx and its own test, so task 6.1's removal is contained.
- **Dashboard Move to precedent:** `DashboardListRow.tsx:11,172` opens `DashboardMovePicker` from the ActionsMenu.

Defects found (round-1 CR 2 was revised, but the revision rests on two wrong premises):

- **D8 says the overview tables have no `ActionsMenu`. ConnectorsPage has one.** `ConnectorsPage.tsx:17,290-329`
  renders `<ActionsMenu label="{name} actions">` with Edit and Delete (plus Test connection below the breakpoint).
  Delete is a menu item, not an inline button, and connectors have no Share. D8's rule ("an inline 'Move to' button
  beside the existing inline Share and Delete buttons") describes the pipeline and source tables only. For connectors
  it can be read two ways: a menu item that opens the picker (the dashboard precedent), or a new inline button next to
  Test connection. Task 5.1 does not choose. The ticket's AC "Interactions match dashboard folders" points to the menu
  item. Either is buildable, but the planner must pick one.
- **The viewer-grantee scenario contradicts an existing requirement and current behaviour.** The new spec scenario
  "A viewer grantee can file a shared pipeline from the table" requires the row to offer "Move to (and no Share or
  Delete)", and D8 says "(without Share/Delete)". Today Delete renders on every row, grantee rows included:
  `PipelinesPage.tsx:149` always passes `onRequestDelete`, and `PipelineListTable.tsx:235` gates Delete only on
  `onRequestDelete != null`. Only Share is gated on `isOwner` (line 225). The base requirement "Delete lives on the
  overview rows" (`openspec/specs/app-shell-rail/spec.md`) says "offer Delete as a row action on every row", and no
  delta modifies it. So the plan quietly removes Delete from grantee rows with no MODIFIED delta, no decision and no
  task, and an implementer has to either break the unmodified requirement or fail the new scenario.

### Verdict: REFUTE

Both revisions are small artifact edits. The architecture (D1-D7, D9, D10), the RLS design and the AC coverage are
sound and verified, as in round 1.

### Change Requests

1. **Correct D8's premise and choose the connectors Move to control.** State that ConnectorsPage already uses an
   `ActionsMenu` (Edit/Delete, Test connection when narrow), and decide where connectors' Move to lives. Recommended:
   a "Move to" `ActionsMenu` item that opens the shared move picker anchored to the row, as `DashboardListRow`
   does. Keep the inline button for the pipeline and source tables. Name the choice in task 5.1, with a keyboard test
   (open the menu, choose Move to, pick a folder).
2. **Resolve the grantee-Delete contradiction one of two ways.**
   (a) Drop "and no Delete" from the resource-folders scenario and D8, so a viewer grantee's row offers Move to and
   Delete, as it does today, and no Share. This is the minimal option and stays in scope.
   (b) If Delete is meant to disappear for non-owners, add a MODIFIED delta for "Delete lives on the overview rows"
   ("every row the caller owns") with the reason, and add an isOwner gate and its test to task 3.1.
   Option (a) is recommended, because hiding Delete is unrelated to folders.

### Non-blocking notes

- The app-shell-rail scenario "Sources show the soonest scheduled run" no longer mentions "the pipeline running then",
  which the base scenario named. If the current UI shows that pipeline's name, say whether a full-list row keeps it.
- PipelineListTable's extra-cell `colSpan={showActions ? 7 : 6}` (line 253) and the folder header rows' full span
  must stay consistent once the actions cell always renders. Check this at the final gate.
