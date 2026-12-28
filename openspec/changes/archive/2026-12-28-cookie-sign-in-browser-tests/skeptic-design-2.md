## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD cc598434ddae4476f099b5a32777c0873aac0084; the change directory is still uncommitted. No browser test was run.

### What I verified (with evidence)

- **Measurement.** The ten `runs/r*-*.json` stats each say 42 expected, 0 skipped, 0 unexpected, 0 flaky. `ana.txt` matches step1-measurement.md.
  I recomputed 742 x 2.27 x 1.45 x 0.508 / 60 = 20.7 minutes, and the range 18.3 to 33.4 from 2.08 / 1.40 and 3.52 / 1.51. The 5-minute gate is passed.
- **Counts.** The per-section sums of call-sites.txt give: blank 725 + separate 121 = 846 = 742 ran + 104 skipped; shell-then-blank 5 + 7 = 12; shell 54.
  Keep is 1 + 16 + 8 = 25. All match the table. The proposal's "1,380" and "1,115" follow from it (1,381 and 1,116).
- **D3 / D3a.** `registerAndLogin` and `loginThenIsolate` read in full. The 34 separate-call sites now have their own section in call-sites.txt, and it
  agrees with skeptic-split.txt (34 sites, 121 tests). The 7 shell-then-blank separate sites are marked too.
- **D4.** hel1715 has no `isolate` flag; hel1562:59 is the only listed spec on a switched path. hel1757 and hel1859 reach no shared login helper.
- **D5.** `goto("/")` outside the landing and sign-in specs is only hel2094.
- **D7.** `cell.ts:131` signs in over `request` and copies the cookie at :139; `focus-presence-guard.spec.ts:168` copies the register session. As described.
- **D8a.** `support/hel2043-proposal-card.ts` seeds and then calls `loginThenIsolate`. As described.
- **Verification.** `playwright.config.ts` has separate `dev` and `prod-build` projects and a `testIgnore` list, so the plan's three-way treatment fits.

### Stated selection criterion

"The owner's limit for going on was 5 minutes." (proposal.md). For what switches: "At a call site whose next page action is always its own `page.goto`" and
"Not done where anything reads the open page first, where the test measures a warm load, or where a wrapper serves mixed callers" (design.md D6).

### Prior change requests

- skeptic-design-1.md #1: "**121 of the 846 "blank page" tests (34 call sites) are covered by no decision and no task.**" — RESOLVED.
  - "Fix: add a decision and a task for these sites" — RESOLVED (D3a, task 2.2; leaving a site means listing it).
  - "Some do work between the two calls ... so read each one." — RESOLVED (D3a: "Read each one", and work between keeps its order after the sign-in).
  - "Mark them separately in call-sites.txt." — RESOLVED ("## blank, separate call: 34 call sites").
- skeptic-design-1.md #2: "**D4 is wrong about hel1715.**" ... "Correct the text, and say that request 1's edit must not touch them." — RESOLVED
  (D4: "hel1715 has no flag (four sites blank the page with a separate call), so it keeps the form with no edit; D3a leaves it alone").
- skeptic-design-1.md #3: "**"Every changed test is run" cannot be met as written, and would look met.**" — RESOLVED.
  - "state how the set of changed tests is worked out" — RESOLVED (Verification, changed-tests.txt; see note 2).
  - "which opt-in tests are run with their variable (at least one pass), and which are not run and why" — RESOLVED (one pass with `HELIO_REFRESH_MATRIX=1`; `HEL1575_MEASURE` run or named).
  - files outside the `dev` project — RESOLVED (prod-build run once or left by name to CI; quarantined and regression files type-checked and named).
  - "runs.md must give expected, passed and skipped counts, so a skip is never read as a pass." — RESOLVED (Verification and task 3.2).

The round 1 non-blocking notes on D2, seeded data, cell.ts, the proposal wording and the range were also taken up.

### Criterion drift

Unchanged. D3a applies the same test ("nothing between the two calls uses the page") to the sites that had been left out.

### Verdict: CONFIRM

### Non-blocking notes

1. **Two real sign-out tests sit on a switched path and D4 does not name them.** `hel1575-dashboard-tabs-warm-and-palette-warm-cache.spec.ts:132` ("logout clears
   the browser-stored warm copy") and `:142` ("logout with an already-expired session ...") sign in through `openThreeTabs` (`support/hel1575-dashboard-tabs.ts:306`,
   `isolate: true`), which serves 13 tests. The owner's rule and C2 say sign-out tests keep the form, so these two need `form: true` through that helper.
   D4's phrase "whose subject is signing in" is narrower than C2; C2 wins. The final gate should check them.
2. `count.cjs` cannot name every test that reaches `signInWithCookie` as it stands. It treats the shared helpers as leaf events, does not know `form: true`, and does not see a
   direct call (the two guards). Extend it before making changed-tests.txt, and check that the guards are in the list and hel1562 is not.
3. "The changed tests pass on several CI runs" (ticket, Done when) has no task. C5 explains why, but the orchestrator must keep it, and the real CI saving,
   as open items at delivery. Local passes do not meet it.
4. D5 names only the marker. The form's app boot also leaves theme, accent and appearance caches in browser storage. Look at tests about flashes or cached
   preferences (hel1572) in the same reading as D8a: a cold cache could make a "nothing happened" assertion pass.
5. proposal.md says the guards use the helper; D7 lets focus-presence stay as it was if its population changes. Word the final proposal by the outcome.
