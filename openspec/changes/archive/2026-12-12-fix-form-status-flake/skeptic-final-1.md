## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD: ff5d7582a683c0036eaa988f09f95c85c5d85b5f. Base resolved live with resolve-review-base.sh:
e2d6bd2e17aad2bab18c2326949ff7a77e7bcad9. The code diff covers two files: `e2e/hel1819-form-live-region-gap.spec.ts`
(+/-) and the new `e2e/support/formStackFixture.ts` (200 lines). Nothing changed in frontend/, backend/ or schemas/.

### What I verified (with evidence)

- **Root cause on all four CI failures. I checked the traces myself and did not use the executor's probe.cjs.** I wrote a
  separate node pass over the `*.network` files in scratch `trace1`, `tr2`, `tr3` and `tr4`. In each one the test's own
  `POST /api/panels/:id/submit` got a **429**:
  - 22:24:17.930Z (panel 9ba6c8b5)
  - 00:26:36.739Z (6a6c3dde)
  - 01:45:04.293Z (043e4563)
  - 02:09:38.073Z (2fea28f7)

  Each trace's `0-trace.trace` DOM snapshot holds `form-panel-view__alert"},"Rate limit exceeded`.
- **The traces belong to the named jobs.** I matched them to CI logs:
  - The logs of jobs 150819314394, 150859044445 and 150875728760 show `:201:7` failing with `Received string: ""` about
    6-7 s after the matching 429.
  - Job 150886537532 had no downloadable log in the executor's capture. I fetched it myself
    (`gh api --allow-escape-sequences .../jobs/150886537532/logs`, attempt 1, conclusion failure). It shows `✘ 86 ...:201:7`
    at 02:09:45 and `Received string: ""`, 7 s after the trace's 429. The root cause is therefore proven on all four
    failures, and none of them is a non-429.
- **Product verdict (the test is wrong, not the product).** `FormPanelView.tsx:204` sets `statusText` ("The row was
  added.") only on success, and the refused submit's error is shown in the alert region in every trace. A status message
  is lost only when the submit is refused, and the user still sees that refusal. So the product is correct.
- **The red is genuine, and it was committed first.**
  - 83902a3b9 (red) comes before c890fe5d0 (fix). The red's only e2e change adds the context counter and the
    per-principal guard to the unmodified layout. The route-fulfilled 400 is marked uncharged.
  - I re-ran the red commit's spec myself against the lane stack, from a detached scratch worktree that I removed
    afterwards. It went red from natural traffic: `owner: 117 /api requests, max 60s window 117 (limit 120, target <= 90)`,
    1 failed (the guard), 3 passed.
  - The executor's supplementary induced-burn run (red-guard/green-guard evidence) reproduced the literal empty-status
    symptom locally. That run is supplementary only, as C1 requires.
- **The fix addresses the cause and does not relax the test.**
  - Each test now seeds and drives a fresh principal. The live-region principal owns its form, so the owner-submit
    semantics are kept. The heights measurer is still an editor grantee.
  - The real submit's `waitForResponse` is registered before the click and must return 2xx before the status text is
    checked, so a future 429 will name itself in the failure.
  - No timeout was changed (`setTimeout(90_000)` and `waitForTimeout(1500)` are unchanged). There is no rate-limit or
    backend change. The geometry assertions are untouched.
  - Cleanup now deletes the dashboard, then the pipeline, then the sources, and asserts each call returns 2xx. This also
    fixes the pipeline leak and the 409 on the chart-source delete that happened on every run.
  - C2 holds: the counter is attached in `newActor` before registration, and `dispose` asserts it per principal after
    cleanup.
- **Green, re-run by me.** I ran `nice -n 19 npm ci` in frontend/, then started the lane stack with
  `DATABASE_URL=jdbc:postgresql://localhost:5432/helio_hel2109` and `DB_USER` exported in the same command as
  start-servers.sh (assert-phase PASS). Then I ran the full spec file with `--workers=2 --repeat-each=4` under three
  `nice -n 19` CPU loaders (pids 1571121-1571123, killed by exact PID and confirmed gone). Result: **16 passed**, with
  zero 429s. Worst 60 s windows per principal:
  - gap-light-owner and gap-dark-owner: 65-66
  - live-region-owner: 35
  - heights-owner: 20
  - heights-viewer: 37-38

  The submitting principal now sits at 35 of 120. The busiest principal (66) leaves about 45% headroom, against the
  roughly 6-10% of extra CI polling the traces imply.
- **Gates, fresh run:** `eslint --max-warnings 0` exit 0, `prettier --check` clean and `tsc --noEmit -p e2e/tsconfig.json`
  exit 0 on both files. The files are 244 and 200 lines, both under ~400.
- **AC trace:**
  - AC1: the probe is the four CI traces plus the local induced burn.
  - AC2: the test is fixed, and the product was verified correct.
  - AC3: red 83902a3b9 (my re-run: 117/90), then green (my run 16/16 under load, the executor's 12/12 and 20/20, and the
    post-merge run 8/8).
  - AC4: pr-notes.md says the C11 line for `hel1819-form-live-region-gap:201` is obsolete and that the driver removes it.
- I stopped the servers with stop-servers.sh (`STOPPED ports=7541,10448`). No loader or worktree is left behind.

### Verdict: CONFIRM

### Non-blocking notes
- `e2e/support/formStackFixture.ts:25,27,33`: `FORM_TITLE`, `Actor` and `newActor` are exported, but nothing imports
  them. The spec's `formCard` no longer uses the title.
- `FormStack.create` can fail partway through seeding. `stack` is then never set, so the owner context and the partial
  seed are not cleaned up. The test still fails loudly. The only cost is residue on a failure path.
- In `dispose`, a cleanup failure throws before the budget assertion runs. The guard line is still logged in the
  `finally`, so the cause stays visible.
- The evaluator counted 105-111 cookie-bearing owner entries per trace, where probe-ci.txt counts 125-132. That gap is
  unexplained. It does not change the conclusion, because the backend itself answered `Rate limit exceeded` on the
  submit in all four traces.
- My red re-run used the old layout's cleanup, which left one pipeline and source in the lane-private DB
  `helio_hel2109`. That residue is lane-local only.
