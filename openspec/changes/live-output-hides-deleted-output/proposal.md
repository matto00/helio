## Why

HEL-1895's visual check caught the pipeline page's Live Output column still showing an Output ("Revenue") that the draft
had deleted, after Save & run was refused. The column must show the draft as it stands; showing a deleted Output (its
name in the picker, its rows in the body) misleads the editor about what the draft contains.

## What Changes

- Probe the root cause first (refusal-specific stuck state, a skipped preview refresh, retained rows of the deleted
  Output, or the column's idle-coalesced render lagging a structural change) and record the probe.
- Fix the confirmed cause so that, after a refused save (and in general once the draft deletes an Output), the column
  never shows the deleted Output: neither in the "Displayed Output" picker nor as the rendered Output.
- A red-first regression test (jest, or e2e when the cause only reproduces in the browser), failable by mutation.

## Non-goals

- No change to the draft-save request, the refusal notice text, or the backend (HEL-1895 owns those).
- No change to the burst-coalescing contract for ordinary row/config edits (HEL-1632's "A continuous burst of edits still
  updates the view" stays as is).
- No new copy or empty-state design: when the deleted Output was the displayed one, the column falls back exactly as the
  existing resolution already does (picked, else the selected step's Output, else the first Output, else the existing
  no-Output hint).

## Capabilities

### New Capabilities

### Modified Capabilities
- `pipeline-live-output-column`: adds a requirement that an Output the draft deleted is never displayed, including after
  a refused save.

## Impact

Frontend only, under `frontend/src/features/pipelines/` (live Output column and/or the draft preview client, per the
probe). No schema, API, or migration change.
