## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed cold: ticket.md, proposal.md, design.md, tasks.md, .openspec.yaml (skip_specs: true), workflow-state.md,
skeptic-design-1.md, the lane constraints and the driver brief p2233.txt. HEAD = 92412ad1e5dd9728a1872057297648c2255b5ebd
(origin/main tip); the change dir is untracked (planning only, no code diff).

### What I verified (with evidence)

- **Spawn cwd**: `assert-cwd.sh` -> `READY ambient=/home/matt/Development/helio/.concertino/scratch/driver branch=bug/google-sheets-return-e2e/HEL-2233`.
- **Call sites in D3 / tasks 4.2 are right on base 92412ad1e.** `grep -n "Connect Google Sheets\|waitForURL"`:
  connector-list :43/:44, :82/:83, :142/:143; return :44/:47 (round trips); return :117 followed by
  `waitForURL(/accounts\.google\.com/)` at :118 (stops on Google, excluded, correct); form :34 (no navigation, excluded,
  correct).
- **File lengths in Risks are right**: `wc -l` gives connector-list 170, form 123, return 182, hel514Sheets.ts 96.
- **CI triggers (D4)**: `.github/workflows/ci.yml:3-7` is `push: [main]` and `pull_request: [main]` only. D4 no longer
  relies on `gh workflow run`; full-run `gh run rerun` or successive pushes is executable.
- **Config facts (D2 context)**: `playwright.config.ts` has no `expect:` block and no `navigationTimeout`;
  `trace: "retain-on-failure"` at :203. The 5 s expect window and the unbounded `waitForURL` claims hold.
- **CI signatures, re-pulled fresh**: `gh run view --job 157738970537 --log-failed` (failure lines only) shows
  return.spec:23 desktop and phone failing, with "waiting for https://accounts.google.com/o/oauth2/v2/auth?state=stub
  navigation to finish" at `:49:54` and "waiting for navigation to finish" at `:48:48`. That matches design.md Context.
  Job 157738970537 is now cited (round 1 non-blocking note addressed), and the hel588 job 157351110154 is called out
  as not this bug.
- **H4 fix path is real**: `e2e/support/rateWindowReset.ts:13` defines `RATE_WINDOW_RESET_PATH =
  "/api/test-hooks/rate-limit/reset"`, so the "existing test-only hook" in D3 H4 exists.

**Round-1 revisions, checked one by one:**
1. CR1 (measurable H1/H2 line, bound derived from measurement): **addressed**. D2 names the timeline points and the
   in-trace `page.goto("/sources")` baseline, and states when H1 holds and when it does not. D3 and standing constraint
   C1 require `BOUND` to come from that measurement, never the test timeout. Tasks 2.1 and 4.1 carry it.
2. CR2 (server logs, H4, every signature explained): **addressed**. H4 is defined in Context. D2 reads targeted log
   lines for Vite reloads and 429/non-2xx, and requires root-cause.md to explain :45, :87, :49 and the 50.9 s :48
   phone run. Tasks 2.2 and 2.3 carry it.
3. CR3 (arm before click; scope): **addressed**. D3 H1 shows `const landed = page.waitForURL(...); await click; await
   landed;` with the four sites named and form :34 / return :117 excluded with reasons. Tasks 4.1 and 4.2 match.
4. CR4 (executable CI proof): **addressed**. D4 gives the mechanism, labels the runs PROOF apart from C11, defines "the
   legs" as every leg running a hel514 file, says how an unrelated-flake leg counts, and resets the count on any hel514
   failure. Standing constraint C2 carries it.

**Fresh adversarial checks on the current artifacts:**
- No placeholders or TBDs that block work. The fork is a real decision procedure with a discriminator per hypothesis,
  which is the right shape for an unknown root cause.
- No contradictions. Proposal Non-goals (no retries, skip or timeout increase), design Non-Goals and C1 agree. The
  proposal's conditional MODIFIED delta matches D3 H2 and task 3.2.
- AC coverage: AC1 (root cause with red reproduction) maps to tasks 1.x and 2.x. AC2 (several green CI runs, desktop and
  phone) maps to D4 and C2. Each run counts only if every hel514 test is green, so both projects are covered.
- The arm-before-click wait at return :44 is safe across the per-theme loop. After the first round trip the URL is
  `replace`d to `/sources`, so the second iteration's armed `waitForURL(/\?googleSheets=connected/)` does not resolve
  early on a stale URL.

### Verdict: CONFIRM

### Non-blocking notes

- tasks.md has no explicit task for D4 (push, collect three consecutive PROOF runs with run ids) or for writing D5's
  line ranges into the PR body. Task 4.6 records the ranges, and C2 governs labelling. Add a task "5.1 D4 CI proof" and
  a task "5.2 D5 PR body ranges" so AC2's proof is not left implicit across the executor/delivery handoff.
- Task 1.4 lists three job ids but leaves out 157351110388 (e2e 6, a7a4c4c5d, connector-list :59 at :87). That
  artifact is worth downloading too while it is inside the 7-day retention.
- workflow-state.md still says `TICKET_TYPE: feature`. This is a Bug, so the systematic-debugging law applies. The plan
  already follows it.
- H4 says "evidence that the reload/429 no longer occurs" but names no red-first form. If H4 is confirmed, the red should
  be the CI log line (or a local reproduction) that shows the reload or the 429. Then the same check should find no hit
  after the fix.
