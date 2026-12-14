## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed commit: bbb524105b8884835eea585f2f24b29501e94dd0 (base 97200f8693db28c8896e95542593b103dea7cec4, resolved live via resolve-review-base.sh).

### Phase 1: Spec Review — PASS
Issues: none blocking.

- AC1 (root cause first, evidence recorded): met. `root-cause-red.txt` records a deterministic commit-observer probe
  showing a committed DOM state `{rows: 2, tabStops: 0}`: the first commit that shows rows has `activeCell === null`
  because the default is set in a passive `useEffect` (`useDatasetRowGridDerived.ts:46-59`). On the question of
  whether this connects to the CI failure: the CI assertion reported exactly this state. `findByText("row-0")` had
  resolved, so rows were on screen, and 0 `td[tabindex="0"]` were found. The only ways to get 0 tab stops with rows on
  screen are a null `activeCell`, or one that points at a row or column that is not rendered. The fix rules out both
  by construction (see Phase 2), so it closes every path to the CI observation whatever the task ordering on the CI
  worker was. The exact CI ordering was not reproduced: a 5-run CPU-load attempt did not reproduce it, and the
  executor reports that honestly. One plausible mechanism, which I did not verify: React's scheduler yields every
  ~5 ms, so on a starved worker the effect-plus-re-render spans several macrotasks, and RTL's `setTimeout(0)` drain
  can run in between. Proving that mechanism is not required, because the fix makes the state unobservable.
- AC2 (fix the product if it briefly has no tab stop): met. The product fix is in `DatasetRowGrid.tsx:87-90` and
  `datasetRowGridHelpers.ts:6-23`. The change adds no timeouts, retries or `retryTimes`.
- AC3 (a probe that is red before the fix and green after, and repeated 3-worker runs): met, and confirmed by my own
  runs (Phase 2).
- Tasks 1.1-3.4 are all checked and match the diff. No scope creep.
- No regression: the full suite passes (see Phase 2).
- No API or schema change. `skip_specs: true` is correct, because `openspec/specs/dataset-row-grid/spec.md` already
  requires one roving tab stop.
- `workflow-state.md` has an empty CONSTRAINTS list (`[]`), so there is nothing to honor.
- Minor: design.md Context says "React 18". The stack is React 19.3, which `root-cause-red.txt` already corrects.
  This is non-blocking.

### Phase 2: Code Review — PASS
Gates I ran myself in WORKTREE_PATH at bbb524105:
- `npm run lint`: exit 0
- `npm run format:check`: exit 0 ("All matched files use Prettier code style!")
- `npm run typecheck`: exit 0
- `npm --prefix frontend run build`: success (dist/sw.js generated)
- `npm test` (root + frontend, local cap of 3 workers, nice 19): root 134/134 suites, 1377 tests passed. Frontend
  1207/1207 suites, 12247/12247 tests passed. Exit 0.

Mutation check (the executor did not run one; I did). I created a scratch detached worktree at bbb524105, restored
only `frontend/src/features/sources/ui/DatasetRowGrid.tsx` to the base version (so the fix is reverted and the probe
kept), ran a fresh `npm ci`, then ran the probe:
- 6 of 6 runs were RED, every time on `DatasetRowGridTabStopCommit.test.tsx:50` with received
  `[{rows: 2, tabStops: 0}]`. That is the right reason: a committed rows-without-tab-stop state, not a timing or
  setup artefact. `DatasetRowGridFocusAndConflict.test.tsx` itself passed 12/12 in that run, which matches the
  original flake not reproducing locally.
- The probe is therefore a real guard. It is deterministic (no reliance on load), and it fails under mutation of
  the fix. I removed the scratch worktree afterwards (`git worktree list` shows no straggler).

Repeat runs under load (fresh evidence): `DatasetRowGridFocusAndConflict.test.tsx` and
`DatasetRowGridTabStopCommit.test.tsx`, `--maxWorkers=3`, nice 19, with 3 niced busy loops (PIDs 1721146 1721147
1721148, stopped by exact PID and confirmed dead): 10 of 10 runs exited 0, each with 13/13 tests. The executor
claims 20 of 20. I did not re-run all 20. My 10 plus the full-suite pass are the fresh evidence I rely on.

activeCell readers (point (c)):
- `DataGrid` → `DataGridBody.tsx:105` (tabindex), `useDataGridLayout.ts:65-89` (arrow-key navigation) and
  `useDataGridLayout.ts:107-121` (focus-follow) all receive the derived `activeCell` (`DatasetRowGrid.tsx:314`).
- `useDatasetRowGridEditing` (Enter/F2/Delete handlers at `useDatasetRowGridEditing.tsx:319-338`) receives the
  derived `activeCell` (`DatasetRowGrid.tsx:114`).
- `focusActiveCell` and the editor focus-return (`useDatasetRowGridDerived.ts:98,112`) query the DOM for
  `td[tabindex="0"]`, which is rendered from the same derived value.
- So every reader sees one consistent value. No reader still uses `storedActiveCell`.
- Focus-follow and identity change: the derived default is a fresh object until the retained effect stores an
  equal-valued one, so `activeCell`'s identity changes once. That re-runs focus-follow, which is a no-op unless focus
  is inside the table, and even then it targets the same cell (`cell !== document.activeElement` guard). No
  behaviour change.
- Re-default on page change and row delete is preserved. `resolveActiveCell` applies the same rule as the retained
  effect (stored cell if its row and column exist, otherwise first row and first column, otherwise null), and it now
  takes effect in the same commit instead of one commit later. The existing page-change test
  (`DatasetRowGridFocusAndConflict.test.tsx:58`) and the delete/conflict tests pass.
- No focus is stolen. The probe asserts `!container.contains(document.activeElement)`, and the live browser check
  confirms it.

Code quality: the new helper is small and pure. The comments state the why or the contract, in line with
CONTRIBUTING "Comments". There is no dead code, no `any` and no new dependency. File sizes: `DatasetRowGrid.tsx` is
321 lines and `datasetRowGridHelpers.ts` is 70, both under the ~400 budget. No DESIGN.md [mechanical] surface was
touched (no CSS or markup change).

Point (d): the executor once piped jest output through grep. That run was the non-reproducing CPU-load attempt
recorded in `root-cause-red.txt`, it is disclosed, and no claim rests on it: the deterministic probe is the
load-bearing evidence. I record it as a process deviation only, not a code defect.

### Phase 3: UI Review — PASS
The trigger matched (`frontend/**`). I started the servers with `start-servers.sh` against a lane-private DB
(`helio_hel2133`), `assert-phase servers` passed, and I stopped them with `stop-servers.sh`. The shared Playwright
browser was on `about:blank` with no dialog before I used it, I used only port 7565, and I returned it to
`about:blank` afterwards.
- Happy path: I registered a throwaway user, created a 3-row dataset source via the API and opened
  `/sources/<id>`. The grid rendered 3 rows with exactly 1 `td[tabindex="0"]` ("row-0"), and focus was not inside
  the grid on load.
- Keyboard: I focused the tab stop and pressed ArrowDown. There was still exactly 1 tab stop, now "row-1", and DOM
  focus followed it.
- Console: 0 errors.
- Breakpoint resize: not exercised. The diff changes no CSS, markup or layout, only which cell carries
  `tabindex=0` in the first commit.

### Overall: PASS

### Change Requests
None.

### Non-blocking Suggestions
- design.md Context still says "React 18 flushes passive effects..."; consider correcting it to React 19.3 when
  archiving, so the record matches `root-cause-red.txt`.
- The `useEffect` in `useDatasetRowGridDerived.ts:46-59` now only keeps stored state in sync with what
  `resolveActiveCell` already renders. Its comment (lines 40-45) still describes it as the mechanism that makes a
  cell tab-reachable. A one-line note that rendering now goes through `resolveActiveCell` would stop a future reader
  "fixing" the two rules apart.
- The probe's 50 ms drain (`DatasetRowGridTabStopCommit.test.tsx:44`) is a fixed wait. It is not load-bearing for
  the red direction, because the bad state is the first synchronous commit. If it is kept, consider a one-line
  justification of why a later bad state could not escape it.
