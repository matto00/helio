## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `313b46324e1fddf05b79fd78426cba1e5d623595` (includes the merge from origin/main). The live base from
`resolve-review-base.sh` is `b2144918894c8f459cfafd4ced4a21a776a49295`. The diff against it touches one code file,
`e2e/hel2078-overview-widths.spec.ts` (+40/-2). Everything else is openspec markdown and evidence. There is no product,
schema or contract change.

Evidence persisted (durable refs):
- R20: `/home/matt/Development/helio/.concertino/runs/HEL-2143/evidence/.concertino/scratch/HEL-2143/skeptic-final-repeat20.txt`
- FULL: `/home/matt/Development/helio/.concertino/runs/HEL-2143/evidence/.concertino/scratch/HEL-2143/skeptic-final-fullspec.txt`
- LBL: `/home/matt/Development/helio/.concertino/runs/HEL-2143/evidence/.concertino/scratch/HEL-2143/skeptic-probe/labels.txt` (script: `.../skeptic-probe/labels.cjs`)

All runs used the lane servers on 7575/10482. They were started by start-servers.sh in the same command as the
`helio_hel2143` DATABASE_URL and DB_USER, and `assert-phase.sh servers` printed PASS. Playwright ran with the same
DATABASE_URL, DEV_PORT=7575 and 2 workers under `nice -n 19`, after `npm ci`. The servers were stopped with stop-servers.sh.

### What I verified (with evidence)

- **Cause is real (AC1).** `PipelineListTable.tsx:243` renders "Updated" with `formatRelativeTime(updatedAt, now)`,
  with `now` coming from `useNow(60_000)` (`Date.now()`). The pipelines table has no min-width. `PipelinesPage.css` has
  nowrap columns and `width: 100%`, so its 700 px is a content width that follows the label.
  - My own probe (LBL) measured label spans at `--text-sm` with the app's web font loaded. "4/5/6/8/9 seconds ago" are
    each 94.000 px; "7 seconds ago" is 93.000 px. This reproduces the 700 to 699 delta exactly, independently of the
    evaluator.
  - With font requests aborted, every label is 96.000 px. So the fallback face is wider, which supports H4 (705).
  - In that blocked case `document.fonts.status` still reads "loaded". So `document.fonts.ready` alone would NOT have
    been a sufficient wait. The spec's per-cell `document.fonts.check` on the primary family is the right guard, and
    `mutation-block-fonts.txt` shows it fails (received false) when fonts are blocked.
  - The committed probe (`probe-pinned-clock-widths.txt`) shows the table width moving with the label: 10 s gives 706,
    11 s gives 702, 12 s gives 705, "2 minutes ago" gives 697. The scroller's rect, clientWidth and scrollWidth are
    integral and stable, which rules out H2 and H3.
- **Fixed at the cause, not masked (AC2).** The spec pins `page.clock.setFixedTime(updatedAt + 5000)`. The anchor is the
  server's own timestamp, so runner and server clock skew does not matter. `setFixedTime` fixes only `Date`, and timers
  still run, so nothing else stalls.
  - The spec asserts `toContainText("5 seconds ago")` before it measures. If anything ever renders a different label,
    the test fails loudly instead of measuring the wrong label. `Math.floor(5000/1000)` gives exactly "5 seconds ago".
  - The exact `toBe(700)` is kept, with no tolerance added.
- **Sound on a slow CI runner.** With a fixed clock the label no longer depends on elapsed time, so how slow the runner
  is cannot change the label. The only time-dependent step left is the font poll (expect default of 5 s), and it fails
  with a named message rather than a wrong width.
- **Test purpose preserved.** A folder-only rule leaking in still changes the width.
  - `mutation-widen-712.txt` (min-width: 712px) fails with 712 vs 700 at both widths.
  - `mutation-narrow-694.txt` fails with 694 vs 700.
  - Both files are raw Playwright output, each with "2 failed".
  - The sources expectation (`= wrapper`) and the connectors expectation (880) are unchanged.
- **Test-only is correct.** The table is content-sized by design (a nowrap phone scroller). A product `min-width: 700px`
  would hide a shrinking leak. Tabular numerals would alter product typography to suit a test. Neither is needed.
- **AC3, my own run (R20).** `--grep "no folders" --repeat-each=20 --workers=2` ran 40 tests in 2.8 minutes, exit 0. The
  pipelines table measured 700 in 20 of 20 runs at 375 px and 20 of 20 at 390 px. The executor's
  `green-repeat20-with-font-wait.txt` is raw runner output and agrees (40 passed).
- **Whole file (FULL).** 12 passed, exit 0.
- **Red evidence.** The unmodified spec never failed locally (`red-unmodified-spec-repeat20.txt`, 40 passed, all 700).
  The brief allows direct measurement in that case, and the probe file plus my LBL probe supply it. This is disclosed in
  tasks 1.1.
- **Gates on the changed file.** `eslint --max-warnings=0` exited 0, and `prettier --check` on the spec and the change's
  markdown exited 0. The spec is 239 lines, under 400.
- **UI review.** Not applicable: no `frontend/**` change.
- **mtime evidence.** No claim here rests on mtime or directory ordering.

### Verdict: CONFIRM

### Non-blocking notes
- The spec comment says "'7' is narrower". That is now measured (LBL: 93 px vs 94 px for the label), so the comment is
  accurate.
- On a very slow runner, if the web font takes more than the 5 s default to load, the font poll could time out. If that
  happens, the poll's message names the cause, so it is diagnosable rather than another silent 699. A longer `timeout`
  on that poll would be cheap insurance if it ever shows up.
- `evaluation-2.md` is untracked in the worktree (`git status`). The orchestrator should commit it with the delivery
  artifacts.
