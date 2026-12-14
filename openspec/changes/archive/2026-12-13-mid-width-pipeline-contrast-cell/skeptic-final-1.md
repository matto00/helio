## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD bd07d7d08e7588d10e2f50d6bace206e9a28a230 against the live-resolved base bd4fff4198f59098fc67044ff08a6b73b879df09 (`resolve-review-base.sh`, main/origin). HEAD contains the base.

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` printed READY for this branch.
- **Diff scope:** `git diff base...HEAD` touches only `e2e/` (one new part spec, one new support helper, and the narrow support file grown to 261 lines) and this change dir. There are no `frontend/**` or `backend/**` changes, so the branch's app code is identical to main (bd4fff419). No file is over 400 lines.
- **Gates, re-run by me:** `eslint --max-warnings=0` on the 3 changed e2e files was clean. `prettier --check` on those files and the change dir was clean. `tsc --noEmit -p e2e/tsconfig.json` was clean.
- **AC1 (a cell inside the band, both themes, booted through `gotoAndAwaitAppBoot`):** `NARROW_WIDTHS` gains `{width: 1160, routes: ["pipeline-detail"], disclosureSpine: true}`. It is registered by `e2e/state-surface-contrast-guard-narrow-1160.spec.ts` through the shared `registerNarrowCells`, which loads every cell through the existing boot path. `measurements.md` re-measures the band on current code as 1066..1262 px, bracketed at 2 px steps. 1160 sits well inside it. `assertDisclosureSpine` fails loudly if the layout drifts (`layout-mutation-run.txt`: forcing 1300 fails on `data-live-layout "column"`).
- **Fresh run by me:** with the lane DB, servers on 7551/10458, 2 workers and nice 19, both cells passed (light 28.0 s, dark 28.1 s, 28.8 s wall). The log shows the toggle probed in the as-loaded view (doc id 40). It also shows the open view `/pipelines/:id@1160:output-open` sampling 2/2 elements (the handle and the toggle). Results: 85 resolved, 0 unresolved, fail=0.
- **AC2 (red by mutation, green on main):**
  - `red-run.txt`: removing the `.live-output__toggle:hover` block fails both themes, naming only `live-output__toggle`, both as loaded and open.
  - `open-red-run.txt`: neutralising only the disclosure handle's hover fails only in the `:output-open` view.
  - `outside-slot-mutation-run.txt`, plus the evaluator's own independent mutation at a different site, shows the out-of-slot invariant can fail (40 to 41).
  - The pasted outputs are specific and consistent with the code. As a read-only reviewer I did not re-mutate.
  - "Green on main" holds: the frontend is byte-identical to main, and my green run is that measurement.
- **AC3 (runtime kept small):** I measured about 28 s per cell, on par with the existing 1000 px cells (about 24-28 s). `measurements.md` records the shard-weight default and the balanced leg effect. The open pass is scoped to the Output slot to keep the cost down, and the invariant guards the soundness premise of that scoping.
- **Logic review:**
  - The two-stamp open pass clears the old ids and re-stamps before probing, so stale ids cannot "cover" new elements.
  - The partition is asserted over the slot's stamped count, and `MAX_ELEMENTS_PER_VIEW` is not raised.
  - The identity invariant compares lists, not counts, so swaps are caught.
- **UI judgment:** not applicable. There is no UI change, only a test that measures existing UI.

### Verdict: CONFIRM

### Non-blocking notes

- `e2e/support/state-surface-contrast-guard-disclosure-spine.ts` has a misplaced doc comment. The long "OPEN-disclosure pass" JSDoc now sits above `outOfSlotIdentities`, not above `probeOpenDisclosure`. The evaluator also flagged this. It is worth moving if another commit happens.
- The open pass's population is thin: the handle plus the toggle. Seeded pipelines have no Output, so the opened body is only the "No Output yet" hint. Controls inside an opened Output with real rows are not measured at this width. That is outside this ticket's ACs, but it is a candidate follow-up for the orchestrator to weigh.
- `green-run.txt` records one unexplained combined-run failure of both `/home @1100` cells (the failure text was not captured). It did not reproduce in two reruns, and those cells are untouched by this change. Under lane C11 it is a finding to report upward, not a blocker here.
