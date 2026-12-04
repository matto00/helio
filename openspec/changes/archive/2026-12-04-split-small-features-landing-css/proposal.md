## Why

At 275e6a7b7, 12 tracked files in the nine smaller `frontend/src/features/` folders and `frontend/src/landing/` are
over CONTRIBUTING.md's ~400-line limit (7,565 lines (the ticket's "7,625" is a mis-sum; counts identical to the HEL-1947 inventory's 3e group at 64a64faed)). This
change is sub-wave 3e (HEL-1969), the last planned sub-wave of the frontend file-length cleanup (HEL-1947), one PR per
sub-wave by owner ruling. It reuses the confirmed method of sub-waves 3a-3d. It also folds in the owner's 2026-12-03
ruling from 3b: the PipelineDetailPage test parts must stop depending on state leaked across describe blocks.

## What Changes

- Split the one over-limit production module, `features/settings/state/settingsSlice.ts` (649), into siblings behind
  the original path (state types/initial state, thunks); the slice, its reducer, actions and every export stay
  importable from the original path, so no importer changes and the store shape is unchanged.
- Split the 2 over-limit stylesheets (`features/home/ui/HomePage.css` 962, `landing/landing.css` 615) into ordered parts
  behind import-only entries, built CSS byte-identical; jest tests that read them as text by path are repointed to
  `readCssWithImports`.
- Split the 9 over-limit jest test files into `<stem>.<topic>.test.ts(x)` parts, titles, describe chains, hooks and
  bodies verbatim, with shared declarations and mock factory bodies in helpers under the feature's `test/` folder
  (owner ruling D4a).
- PipelineDetailPage test parts (`features/pipelines/ui/PipelineDetailPage*.test.tsx`): every top-level describe that
  only passes because an earlier describe's `beforeAll(stubDialogMethods)` or `analyzePipeline` mock default leaked
  into it gets its own setup. Test-only; titles kept; each part green alone and in reverse/random order.
- Close-out check for HEL-1947: list every tracked file under `frontend/` still over ~400 lines.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

None. Structure-only refactor plus test-setup isolation; `.openspec.yaml` sets `skip_specs: true`.

## Impact

- Code: the 12 files and their new siblings, new test helpers under `features/<feature>/test/`, the CSS readers and
  guards named in design D3/D5, and the PipelineDetailPage test parts (setup only). No backend, schema, CI or release
  change; no production behaviour change.
- Identical jest title multiset (plus none removed), identical export surfaces, identical built CSS, identical store
  shape and action types.

## Non-goals

- No behaviour or visual change, no bug fix, no flake fix (raised as follow-up triage).
- `frontend/index.html` (422 lines): outside HEL-1947's stated scope (`frontend/src/`); recorded by the close-out check
  (design D8), not split here.
- Line citations already stale at base (HEL-1980).
