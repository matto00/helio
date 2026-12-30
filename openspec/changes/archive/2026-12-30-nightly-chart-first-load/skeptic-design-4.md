## Skeptic Report — design gate (round 4, skeptic-design-4.md)

Reviewed at HEAD `85a680341b9d5173d2ae6c138bc850bf8badc34f`, plus the uncommitted edits of `ticket.md`, `proposal.md`, `design.md` and
`tasks.md`. No servers were started and no browser test was run. The jest config was not changed: I built the old and the new config
as scratch files.

### What I verified (with evidence)

- **D4's cause is real and the planned repair works.** `jest --listTests` with today's config and with the three patterns anchored to
  `<rootDir>`:

  | Run from      | Old config | New config |
  | ------------- | ---------- | ---------- |
  | this worktree | 0 files    | 144 files  |
  | main checkout | 144 files  | 144 files, the same list (`diff` empty) |

  In this worktree the 144 files are exactly the tracked test files outside root `frontend/`, `e2e/` and `openspec/`. None is missing
  and none is extra. Lists: `/home/matt/Development/helio/.concertino/runs/HEL-2335/evidence/skeptic-design-4/`.
- **"No tracked test file lies in another folder of that name": confirmed.** `git ls-files` finds no nested one.
- **The frontend suite does not have the fault.** `frontend/jest.config.cjs` uses `<rootDir>/src/**` and has no ignore list.
- **The search result in D4 holds as far as reading can show.** I searched the check scripts, configs and hook for folder names used
  in a match. The other hits test repo-relative paths (`check-test-rules/kinds.mjs`, `check-e2e-guard-boot-wait.mjs`,
  `type-check-coverage.test.js`) or fixture text. Playwright's `testIgnore` holds file names only. ESLint's ignores are relative.
  Running the hook steps from other paths (task 1.11) is the right check on top of that.
- **Scope matches the ticket's added section.** The change is ignore patterns only, in its own commit with hooks on, with one search
  and a rule for repairing or reporting a hit. A commit that touches `jest.config.cjs` is not `reports-only` in `precommit-scope.mjs`,
  so the full hook will run on it.
- **D1 to D3 are unchanged since round 3 and are built as written.** `e2e/support/chartReady.ts` has the three steps with 15 s, 15 s
  and the default 5 s. The diff of the design holds only additions for D4.

### Stated selection criterion

For D1: "15 s is the ceiling `waitForPanelGrid` and HEL-1651's wait already use for "the app's data is on screen". Steps 1 and 2 wait
for an event, so a fast page passes them at once. This goes further than HEL-1651, where the 5 s still covered loading the chart's code:
now it covers only the drawing. A chart that never draws still fails within 5 s, and a chunk or an answer that never comes fails with its own name."

For D4: "as HEL-880 already did for the worktrees pattern beside them. All three mean the folder at the repo root: no tracked test file
lies in another folder of that name."

### Prior change requests

- skeptic-design-1.md #1: "**A nightly copy with the same cause is missed, and the design says there is none.**" Three parts:
  - "add this place to D2 and to task 1.2, using `waitForChartCanvas(d)`. `OutputPreviewPane` renders the same `ChartRenderer`, so the selectors match inside the dialog. Keep the height poll that follows it;" — RESOLVED (D2 names `cases.ts:54`, scoped to the dialog, height poll kept; task 1.2 agrees; the file is changed in `85a680341`).
  - "add `hel1774-modal-scroll-pipeline-editor.spec.ts` to the nightly runs of task 1.6, and update the counts in the proposal ("one more nightly copy", "one edited", "the five places");" — RESOLVED (task 1.6 names it; the proposal says "two more nightly copies" and "two edited"; D2 and task 1.2 say six places).
  - "replace the false sentence in D2 with the real list of nightly tests that show a chart and why each is safe." — RESOLVED (the table in D2).
- skeptic-design-2.md #1: "**The load proof covers one of the three affected nightly copies.**" Two parts:
  - "Extend task 1.5 and the Proof section: run the `@nightly` cells of those two files on one core with `cold-run.sh` as well, more than once, and save the table. The script already takes the spec path as an argument." — RESOLVED (task 1.5 and Proof: both files, one core, fresh servers, 2 rounds each).
  - "Say how a red run is read: a failure at `waitForChartCanvas` is a failure of this repair; a failure at another wait is recorded with its own cause and not hidden." — RESOLVED (Proof, "How a red one-core run is read"; task 1.5 repeats it).
- skeptic-design-3.md: CONFIRM, no change requests.

### Criterion drift

Unchanged for D1. D4 is new work with its own reason; it replaces nothing.

### Verdict: CONFIRM

### Non-blocking notes

- **Task 1.10, main checkout:** do not edit the main checkout's `jest.config.cjs` to get the "new" list. Pass a copy of the config
  with `rootDir` set to the main checkout (`jest --config <file> --listTests`), as I did.
- **Task 1.11, `npm test`:** the plan does not say whether "check steps" includes the final `npm test`. The file lists of task 1.10
  already cover it for the three paths, so three more full suite runs are not needed. Write in the saved result which steps were run.
- **Pull request text:** the ticket wants the `jest.config.cjs` change named, and which commits used `-n` and why (`85a680341`). No
  task carries this, so the orchestrator must do it at delivery.
- `workflow-state.md` still says `PHASE: Planning` with `EXECUTOR_RUNS: 1`; check that this is intended after the reopen.
