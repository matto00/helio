## Why

At 8774fe15e, 20 tracked files in `frontend/src/shared/`, `frontend/src/app/` and `frontend/src/theme/` are over
CONTRIBUTING.md's ~400-line limit (14,113 lines; no generated snapshot or JSON fixture in scope is over 400). This
change is sub-wave 3d (HEL-1968) of the frontend file-length cleanup, one PR per sub-wave by owner ruling. It reuses the
confirmed method of sub-waves 3a, 3b and 3c, plus the StrictMode and e2e-selection lessons 3c's CI regression taught.
It also folds in HEL-787 (`MobileNavSheet.tsx`) and four stale line citations the owner ruled into this wave.

## What Changes

- Split the 6 over-limit source modules: four components (`shared/ui/DataGrid.tsx`, `shared/chrome/SidebarItemList.tsx`,
  `app/App.tsx`, `shared/chrome/MobileNavSheet.tsx`), one pure-function module (`theme/appearance.ts`) and one data
  module (`shared/session/sessionModuleStateAllowlist.ts`). Each original path keeps its full export list, so no
  importer has to change.
- Split the 3 over-limit stylesheets (`theme/theme.css`, `app/App.css`, `shared/ui/DataGrid.css`) into ordered parts
  behind import-only entries, built CSS byte-identical. Jest tests that read them as text by path are repointed to
  `readCssWithImports` (design D3 R1); walks over every stylesheet (e.g. `scripts/check-tokens.mjs`) pick up the parts
  unchanged (R2); files that only mention them in comments or labels are recorded with no code change (R3). No
  resolver is added to any file that does not read a stylesheet by path.
- Split the 11 over-limit jest test files into `<stem>.<topic>.test.ts(x)` parts, every test title, describe chain,
  hook and body moved verbatim, with shared declarations and mock factory bodies in helpers under a `test/` folder of
  the area (owner ruling D4a).
- Repoint name-pinned references (path lists, exception tables, file reads, line citations) so every guard still sees
  exactly what it saw before, and repoint the four stale line citations at the rule each means.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

None. Structure-only refactor; `.openspec.yaml` sets `skip_specs: true`.

## Impact

- Code: the 20 files and their new siblings under `frontend/src/{shared,app,theme}/**`, new test helpers under
  `frontend/src/{shared,app,theme}/test/`, the guards and readers named in design D5, and doc/comment-only citation
  edits in `DESIGN.md`, `docs/contrast-audit.md` and `e2e/hel1003-actions-menu-keyboard-reach.spec.ts`. No backend,
  schema, CI or release change.
- Identical jest title multiset, identical export surfaces, identical rendered DOM (with and without StrictMode) in
  every existing test of a split component, identical built CSS.

## Non-goals

- No behaviour or visual change, no bug fix, no flake fix (raised as follow-up triage).
- `PanelCreationModal.tsx`'s duplicate focus trap (HEL-787 note): not touched; follow-up triage if confirmed.
- Every over-limit file outside scope (3e, including `landing/landing.css`).
