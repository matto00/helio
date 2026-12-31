## Evaluation Report — EVAL_CYCLES=0 (evaluation-2.md)

Reviewed: `0193a633f852e8b161546ce8faa3e754e64e84dd` against base `42e33142d50b849240c68813b30d62839fcf9ea0` (resolved live). It renews the PASS of
`evaluation-1.md` after two merges of main (HEL-2258, HEL-2330). The ticket's own code was reviewed there; this report is about the merge result.

### Phase 1: Spec Review — PASS

Issues: none.

- **Nothing was lost.** The added and removed lines of this ticket in `backend`, `frontend`, `schemas`, `.claude` and `docs`, taken against the new
  base, are the same 900 lines as before the merges. So main's side is whole too: apart from those lines the tree is main's.
- **`SKILL.md`**: main adds two entries (live schedules; a source edited while its columns are read) and changes other passages than this ticket's.
  They don't contradict: the new `409` of a refresh is for a read that succeeded and whose settings changed meanwhile; a read Google
  refused still answers `503` or `422`.
- **`GoogleSheetsReadMessageSpec`**: HEL-2258 changed `tick` to `tickAndAwaitRuns` in the scheduled-run test; this ticket's `429`, `500`, `503` and
  `409` cases stand beside it, and all ran.
- The `google-sheets-oauth-grant` and `google-sheets-source` deltas still fit; `openspec validate --strict`: valid.

### Phase 2: Code Review — PASS

Issues: none.

**The new code of main and the Google Sheets texts** (read):

- **Live run**: it goes through `PipelineRunService.submit` like every other run. Its failure ends in `PipelineRunTerminalWrites.executeRunFailure`,
  which main did not touch and which does not look at the trigger, so the fixed text is stored as for a scheduled run.
- **Row figure of a run**: `recordRows` wraps the failure after the text is chosen and hands the same answer on.
- **Slowing a live schedule**: `SizeRefusals` holds an explicit list of size texts; none is a Google Sheets text, so a busy Google does not slow a
  schedule as "too large".
- **Refused token under a live schedule**: a read every 5 seconds that Google refuses still starts at most one refresh in 10 minutes.
- **Source refresh**: only the save after a successful read changed (`ColumnReadAnswer`). A failed read still goes through
  `SourceReadRefusal.connectorFailure`, so `503` with `Retry-After` and `422` are as the spec says. Create and config edit still put the text
  in `fetchError`.
- Main changed nothing in `RestSignIn`, `GoogleSheetsMessages`, the grant service, the token provider, the token client or the grant repository.

**Gates**, all `REUSED` for this commit, exit status 0, logs read in `/home/matt/Development/helio/.concertino/runs/HEL-2331/gate-logs/`:
`lint-1798727515964-2798291.log`, `format-1798727540663-2801789.log`, `test-1798727680517-2815075.log` (14739 frontend tests, 1452 root tests),
`build-1798727682545-2815589.log`.

**Affected backend specs**: 38 suites, 427 tests, 0 failed, run after the merge commit, log
`/home/matt/Development/helio/.concertino/runs/HEL-2331/evidence/.concertino/scratch/HEL-2331/merge2-affected.log`. It names the Google Sheets specs, the live schedule
specs and `LateSourceRefreshSpec`. I did not repeat it.

**Full backend suite**: not run on this commit, by the driver's decision; CI runs it. The last full run is on `d82e49e5e`, before HEL-2258 and
HEL-2330 came in: 17145 passed, 0 failed (`backend-test-1798723117157-1098286.log`).

**Run by me on this commit**, all clean: `check:test-rules`, `check:schemas`, `check:openspec`, `check:scala-quality`, `check:migration-versions`.

### Phase 3: UI Review — PASS (carried over)

Issues: none. The app was not opened again: this ticket's frontend lines are the same as in `evaluation-1.md`, where every state was looked at in both
themes at 1280 and 390 px. Main changed neither Settings > Connected accounts nor the grant panel. The Jest tests of both ran on this commit.

### Overall: PASS

### Change Requests

None.

### Non-blocking Suggestions

- No test runs a live schedule over a Google Sheets source. That it shows the fixed texts follows from the shared code path, by reading only.
- A live schedule makes one accepted case more frequent: when the stored token has expired and Google's token service keeps failing, each read asks for a
  refresh, now up to every 5 seconds. The design leaves refreshes of an expired token unlimited, so this is not a fault of this change.
