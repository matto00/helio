## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD: e254f23507e0e3f7067eec02011c15f761030025. The review base was resolved live: ff77f6e2798a749117d92318896375f19d2c01e4 (origin/main).
Spawn-cwd guard: READY.

### Phase 1: Spec Review — PASS
- AC1 (fix the inline read the same way as HEL-2099): met. `e2e/support/hel1582Phone/stateContrast.ts:104` calls the shared
  `readBackdrop` (`state-surface-contrast-guard/backdrop.ts`) inside the state loop, after `settleTransitions` and
  `readState` and before the reset at :105-109. The pre-loop rest read and the inline walker are deleted, so no code path
  can use a rest read. This matches `probe.ts`'s placement. Unresolved and not-hovered results fail the test, naming the
  control (:160-164, `FAILING_VERDICTS` :67, and the spec's failure filter).
- AC2 (a mutation that turns a hovered-ancestor case red): met, and I checked it myself (Phase 2). The D5 case
  (spec :127-150) injects `.spine-row:hover { background: var(--app-surface-raised) !important }` and asserts both
  `hovered === true` and verdict `fail`, in both themes. The red-run commit 8f825fb94 holds the red evidence
  (red-run.txt) and comes before the measurement change.
- AC3 (fix real findings): none were found, and the evidence agrees. green-run.txt and ratios-before/after.json show 0 of
  72 rows changed. probe-before.txt shows that every hovered control's backdrop is one opaque layer (`--app-bg` or the
  card surface). That is consistent with `PipelineSpine.rowMenu.css` making the row transparent. "none" is recorded in
  tasks.md 2.3 rather than in a findings.md. That is acceptable, because the task text allows "(or "none")".
- Driver note on the boot wait (D7): met at `e2e/support/hel1582Phone/seed.ts:206`. No hel1582Phone `openPipeline` caller
  routes `/api/auth/me`. I grepped this: the only route is in hel1572, which does not use this helper.
- Tasks are all ticked and match the diff. There is no scope creep, no API or schema change, and no app CSS change.
  `CONSTRAINTS` is empty. `openspec validate --strict` passes.

### Phase 2: Code Review — PASS
I ran these myself in WORKTREE_PATH after `cd frontend && nice -n 19 npm ci`:
- `npm run lint`: clean (zero output, max-warnings=0).
- `npm run format:check`: "All matched files use Prettier code style!"
- `npm run check:e2e-types` and `npm run typecheck`: clean.
- No `frontend/**` or `backend/**` files changed, so jest, the build and sbt are not triggered.
- The changed spec file, run in full (2 workers, nice 19, lane DB exported): **2 passed (26.4s)**.
- Independent mutation re-check. I used a throwaway `git worktree add --detach` at e254f2350 under
  `.concertino/scratch/HEL-2112/` and removed it afterwards. In that copy, `readBackdrop` was moved back to a single rest
  read before the loop. The full spec ran **1 failed / 1 passed**. The failure is at spec :147, the step row
  (hovered-row mutation) hover verdict, and the `hovered` assertion at :146 passed. So the red comes from the backdrop
  read, not from an intercepted hover. This confirms the executor's mutation-run.txt.
- Other `openPipeline` callers, beyond the executor's sample: `hel1582-...-sheet-motion-and-probes`,
  `hel1790-hover-probe`, `hel1668-schema-panel-copy` and `hel1582-...-fit-and-touch-fit-and-sheet` gave
  **26 passed (2.4m)**. No flake and no 429 appeared. The candidate flakes :244, hel1668-phone-sheet :184 and :217 were
  not in my runs and were not observed.

Code quality: the measurement is moved into `support/hel1582Phone/stateContrast.ts` (178 lines), and the spec drops from
363 to 220 lines. Both are under budget. The move preserves behaviour apart from the intended changes: the read placement,
the shared walker, and the unresolved and not-hovered verdicts. There is now one backdrop walker (DRY). There are no inline
FQNs, no dead imports and no TODOs. The new fields are typed (`hovered: boolean | null`, `backdropResolved`).

### Phase 3: UI Review — N/A
No trigger path changed: no `frontend/**`, no ApiRoutes, no `schemas/**`, and nothing under `openspec/specs/**` (the delta
is under `openspec/changes/`). No app UI changed. The e2e runs above exercised the live page anyway.

### Overall: PASS

### Non-blocking Suggestions
- The D5 loop asserts dark first, so under the mutation only the dark half is observed red. The light half's
  red-under-mutation is not demonstrated, though by construction it should be. To cover both, collect both themes'
  results and then assert once.
- The spec delta ADDs a new requirement. A MODIFIED delta on the existing "Phone touch floor and state contrast"
  requirement would read more tightly (the skeptic noted this too).
- PR text: state the `openPipeline` caller count as 9 spec files plus c8.ts and maximal.ts, and name the process
  deviation the orchestrator reported (piped test output in one evidence run).
