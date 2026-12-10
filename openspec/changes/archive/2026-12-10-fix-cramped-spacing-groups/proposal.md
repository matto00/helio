## Why

Shaded rows, labels and button groups sit too close to their neighbours in several places the owner named: the
pipeline steps list's sub-lanes crowd the parent lane line, the add-source modal's labels butt against the field above,
and buttons in one group (schema editor, SQL form, panel header) differ in height. DESIGN.md's spacing scale and control
metrics already define the right values; these surfaces do not apply them.

## What Changes

- Pipeline steps list: a sub-lane's label and shaded (selected or hovered) rows keep a token gap from every ancestor lane
  line at every depth.
- Schema editor: "Save schema" and the Prev / Page / Next pager share one control height and one gap.
- Panel header: refresh, fullscreen, the actions-menu trigger and the drag handle render as one identical box.
- Add-source modal (all source types, SQL tab included): one label-to-field gap and one field-to-field gap, helper text
  separated from the chips it introduces, the dataset field table's action column centred on its row, and the action
  row aligned to the form's content edges.
- Sibling audit of the same three patterns; each sibling is fixed or listed on the PR.
- HEL-2050 (SQL tab fields stack with 0 px gap) is folded in (owner triage 2026-12-10) and closes with this change.

## Capabilities

### New Capabilities
- `ui-spacing-consistency`: shaded-row clearance on the steps list, equal heights within a button group, one panel
  header icon-button size, and one spacing rule in the add-source modal.

### Modified Capabilities

## Non-goals

- The dashboard appearance popover (HEL-2030 owns it) and the dashboard toolbar / refine dialog (HEL-2032).
- The pipeline detail panes' resizing and page layout (HEL-2033); only the steps-list row and lane styling changes here.
- ConfirmInline wrapping at 390 px (HEL-2054) and the /sources list at 390 px (HEL-2051): owner ruled both standalone;
  they are listed on the PR.
- No new tokens unless DESIGN.md is updated in the same change; no behaviour change beyond layout.

## Impact

Frontend CSS (and at most small markup changes) under `frontend/src/features/pipelines/ui/spine/`,
`frontend/src/features/sources/ui/` (add-source modal, forms, DatasetSchemaEditor), `frontend/src/features/panels/ui/`
and any shared component the fix touches. New e2e measurement specs; `e2e/hel2010-source-warning-spacing.spec.ts`
assertions for the SQL tab's 0 px gaps change (HEL-2050 folded in); its other assertions stay. No API, schema or backend change.
