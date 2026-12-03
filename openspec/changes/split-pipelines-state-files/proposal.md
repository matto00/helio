## Why

At a6aaa3a54, 20 tracked files in `frontend/src/features/pipelines/` state, hooks, types, services and the files
directly in `ui/` are over CONTRIBUTING.md's ~400-line limit (16,818 lines). This change is sub-wave 3b (HEL-1966) of
the frontend file-length cleanup, one PR per sub-wave by owner ruling. It reuses sub-wave 3a's confirmed method.

## What Changes

- Split the 8 over-limit source modules (`state/stepNarrowing.ts`, `types/pipelineStep.ts`,
  `hooks/useStepCardState.characterization.fixtures.ts`, `state/outputsSlice.ts`, `services/pipelineService.ts`,
  `state/pipelineDraft.ts`, `hooks/usePipelineDraft.ts`, `state/pipelinesSlice.ts`) into cohesive sibling modules.
  Each original path keeps its full export list, so no importer has to change.
- Split `ui/PipelineDetailPage.css` (799) into ordered parts behind an import-only entry, built CSS byte-identical.
- Split the 11 over-limit jest test files into `<stem>.<topic>.test.ts(x)` parts, every test title, describe chain,
  hook, mock and body moved verbatim.
- Repoint working name-pinned references (tests and guards that read a moved file by path, the jest network allowlist,
  the pipeline hover-gating file list) so every guard still sees exactly what it saw before.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

None. Structure-only refactor; `.openspec.yaml` sets `skip_specs: true`.

## Impact

- Code: `frontend/src/features/pipelines/{state,hooks,types,services}/**`, files directly in
  `frontend/src/features/pipelines/ui/`, and the guards named in design D5. No backend, schema, CI or release change.
- Identical jest title multiset, except the pre-declared per-part titles the token-audit sweep generates for each
  new CSS part (design D6a); identical export surfaces; identical built CSS.

## Non-goals

- No behaviour or visual change, no bug fix, no flake fix (raised as follow-up triage).
- `features/pipelines/ui/` subfolders (sub-wave 3c) and every other over-limit file outside this scope.
- Not splitting the JSON fixture `state/__fixtures__/nodeCapabilitiesParity.json` (driver ruling).
