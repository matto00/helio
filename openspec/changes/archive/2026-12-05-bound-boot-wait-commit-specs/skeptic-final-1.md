## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD e00d01ffd1f5b0ae320586d5783ecf6e3e743c2c (merge of origin/main onto fd5ab02f3, c0e7efe5e, 25568fef9).
Base resolved live: 9004b57f4 (`resolve-review-base.sh`, exit 0). `git diff 8fa37ce76 9004b57f4 -- e2e` is empty, so the
executor's base and today's base hold identical specs. The diff touches 3 specs (+37/-1) and the change dir only. No frontend,
backend or schema file changed, so there is no UI to judge (step 4 is N/A).

Every run below: servers via start-servers.sh (PASS servers), lane DB helio_hel1988, DEV_PORT=7420 BACKEND_PORT=10327,
nice -n 19, --retries=0, one Playwright run at a time. Condition (i) = two `taskset -c 0,1 nice -n 19 timeout` busy loops, with
the spec pinned with `taskset -c 0,1` at --workers=2. Base runs used a detached scratch worktree at 9004b57f4 under
.concertino/scratch/HEL-1988/skf/. It contained no env file and was removed afterwards. Servers are stopped and no busy loop is
left (`ps -p` on every PID shows none).

### What I verified (with evidence)

**AC1: the audit is complete.** `git grep 'waitUntil: "commit"' 8fa37ce76 -- e2e` returns the same 8 files that audit.txt
covers. audit.txt also lists the two named flakes. Each block gives weakness yes/no, the base result and whether the spec
changed. hel1562 is honestly marked "weakness by reading, not shown red, unchanged", which follows the rule "do not change a
spec you cannot show red".

**AC3: the hel1763:158 root cause.** I checked it against the CI artifacts myself (scratch/HEL-1988/ci).
- The failing call's "after" snapshot in the trace (`after@call@9374`) contains the canvas inside
  `.output-preview-pane__chart`, at 644px x 240px. So the product did render it.
- The ECharts `containLabel` console line is present in the trace.
- The runner sampler (`runner5/load.ndjson`), relative to the failing test's startTime 22:57:24.725Z:
  - The samples run at a 1 s cadence until +12.1 s (iowait 36.3 %).
  - The next sample is at +16.1 s (iowait 98 %, user 0.4 %), a 3.95 s hole inside the canvas assertion's 5 s window.
- Conclusion: a runner I/O stall, not app boot and not a product defect. This confirms the probe's conclusion.
- One small inaccuracy (non-blocking): probe-hel1763.txt also claims an earlier sampler hole "between +5.1 s and +9.1 s".
  There is no hole there. Samples exist at +5.1, +6.1, +7.1 and +8.1 s, and +4..+7 s is an iowait episode (22-25 %), not a
  gap.

**hel1631: a test race, not a product race.**
- I read `useStepPreviewFetch.ts:99-165`. When a step's preview first activates with no draft
  (`lastFetchedFingerprint === null`, not `paused`), it fetches the saved-step preview immediately. That is the by-design
  selection request.
- Base 9004b57f4, unloaded, `-g server-only --workers=1 --repeat-each=40`: **2 failed, 38 passed**. Both failed at the line-79
  `toEqual([])` with "Expected -1 / Received +3".
- The repeat6 trace shows exactly two saved-step previews. The `test.trace` Received value names step `f280876f...`, which is
  the clicked step's preview, not step 1's (openPipeline already awaits step 1's preview).
- This is the base red the evaluator could not reproduce (they saw 40/40 green), so it now stands on an independent
  reproduction.
- Fix at HEAD, same unloaded condition, x40: **40 passed**.
- Fix at HEAD under condition (i), x20: **20 passed**.
- Guarantee: the assertions after the recorder starts are unchanged. Only the recorder's start moves past a request the
  product issues by design. The executor's paused-fetch mutant (which still fails at the guard) is consistent with this. I did
  not re-run that mutant.

**hel1724.**
- Base under (i), x10: **1 failed** at line 74, `toBeAttached` "element(s) not found", 5000 ms. The evaluator saw 29/30 on
  base.
- Fix at HEAD under (i), x30: **30 passed**.
- The guarantee is kept. I re-ran both documented helper mutants myself, with the HEAD spec in the scratch worktree and
  `support/panelGridReady.ts` mutated, unloaded, x3 each:
  - Dropping the "Loading panels -> 0" step: **3/3 fail**, "no skeleton stub is left among the stack items" (Expected 3,
    Received 6).
  - Dropping the LIVE_STACK_ITEMS step: **3/3 fail**, "the loading skeleton has unmounted" (Expected 0, Received 1).
- `waitForPanelStack` still starts straight after commit. The new wait sits only in the skeleton branch.

**hel1763 fix and its named condition (judgment call).**
- Base plus only the opt-in throttle hook (the executor's stated base condition), `-g desktop --workers=1`:
  - At HEL1651_CPU_THROTTLE=16: **10/10 and then 20/20 passed**, so 0 of 30 red. The run times (about 12 s per test against
    about 5 s unthrottled) show the throttle was applied.
  - At 24x: **1 of 10 red**, at the canvas `toBeVisible` with "element(s) not found" and a 5000 ms timeout, the same message
    as CI.
- Fix at HEAD at 24x, x10: **10 passed**.
- **Ruling:**
  - The mechanism is established by the CI trace and sampler, independently of any local stand-in. The local red is real but
    marginal. The executor's "16x, 3 of 10" did not reproduce for me in 30 runs; host load at the time of their run likely
    contributed.
  - The fix raises a readiness precondition, not the measured guarantee (the spec's guarantee is the dialog/body geometry that
    follows). The executor's mutant, which renders no chart, still fails after the 30 s bound with the named message.
  - A request-wait in the HEL-1850 pattern could not have absorbed this stall, because the stall came after the last request.
    So bounding the gate is the right shape.
  - I accept 16x as the named stand-in, but it is not a reliable reproduction. See the notes below.
- **Ruling on C12 ordering (hel1724's red and fix in one commit):** not blocking. The red is a run of the unchanged base
  commit. The evaluator reproduced it (29/30) and so did I (1/10), so it does not rest on the commit order.

**Gates.**
- `tsc --noEmit -p e2e`: exit 0.
- `prettier --check` on the 3 specs: "All matched files use Prettier code style!"
- `eslint --max-warnings=0` on the 3 specs: exit 0.
- HEL1651_CPU_THROTTLE is set nowhere in `.github/` (grep), so the new hook is a no-op in CI.

### Verdict: CONFIRM

### Non-blocking notes
- The PR body should say plainly that hel1763's local red is a marginal stand-in:
  - The executor saw 3/10 at 16x. The skeptic saw 0/30 at 16x and 1/10 at 24x.
  - The CI trace and sampler are the root-cause evidence.
- probe-hel1763.txt's "+5.1 s to +9.1 s" sampler-hole claim is wrong. That stretch has samples and an iowait episode, not a
  gap. The load-bearing +12.1 s to +16.1 s hole is correct.
- The PR should note that the hel1724 red and fix share commit 25568fef9 (C12), with both independent base reproductions.
- My run outputs are in /home/matt/Development/helio/.concertino/scratch/HEL-1988/skf/ (not committed).
