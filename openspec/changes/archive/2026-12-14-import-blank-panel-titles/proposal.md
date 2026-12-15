## Why

`POST /api/dashboards/import` stores a panel title exactly as sent, so an empty or whitespace-only title is persisted,
although `POST /api/panels` never stores one (it trims and defaults to `"Untitled Panel"`) and `PATCH /api/panels/:id`
refuses one. The web client then builds accessible names such as `" panel actions"` from the blank title.

## What Changes

- Import normalizes each panel title with the create path's rule (`RequestValidation.normalizePanelTitle`: trim, and
  a blank title becomes `"Untitled Panel"`). Import is never refused for a blank title, so exports carrying a stored
  blank title (from earlier imports) still round-trip.
- The web client gets one shared display helper for panel titles; every label, aria-label, tooltip and visible heading
  built from a panel title uses it, so a stored blank title shows `"Untitled panel"` instead of nothing.
- Existing per-site `"Untitled panel"` literals (group step, group editor) move onto the helper.

## Non-goals

- No migration rewriting existing stored blank titles (the display helper covers them; a rename fixes them for good).
- No change to the create or PATCH rules, the dashboard-name rule, or a title max length (none exists today).
- No change to the ask drawer title fallback (HEL-2053), which has its own deliberate wording.
- Editable title inputs keep showing the raw stored value.

## Capabilities

### New Capabilities

- `panel-title-display-fallback`: how the web client displays and labels a panel whose stored title is blank.

### Modified Capabilities

- `dashboard-export-import`: import normalizes panel titles exactly as panel create does.
- `panel-duplication`: duplicating a blank-titled panel names the copy from the default title.
- `patch-set-undo`, `patch-set-apply`: undo and rollback restore a stored-blank title as `"Untitled Panel"` instead of
  being refused by the PATCH rule.

## Impact

- Backend: `DashboardSnapshotImport.scala`, `DashboardSnapshotRepository.scala` (title passed in),
  `PanelMutationRepository.scala` (duplicate), `PatchSetApplyRollback.scala` and `PatchSetUndoInverse.scala`
  (update inverses), new spec tests.
- Frontend: new helper under `features/panels/`, label sites under `features/panels/ui/**` and
  `features/dashboards/ui/Public*`, one new jest test.
- No API shape, schema or migration change.
