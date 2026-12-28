## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD cc598434ddae4476f099b5a32777c0873aac0084; the change directory is still uncommitted.

### What I verified (with evidence)

**The step 1 measurement holds; the gate (5 minutes) is passed.**

- `ana.py` re-run on the raw reports prints the same lines as step1-measurement.md: 42 tests, saving 2.27 / 3.52 / 2.08 / 3.14 / 2.13 s per test.
- All ten `runs/r*-*.json` report 42 expected, 0 skipped, 0 unexpected, 0 flaky, 2 workers. Arms alternate and do not overlap (`runs/load.txt`).
- `git diff` in `probe/` touches only `auth.ts` and `isolateLivePage.ts`, on the base commit.
- `ci.py` re-run: 1,769 tests, 380.8 test minutes, 193.4 runner minutes, ratio 0.508 (run b).
- `reg.py`: 742 blank tests ran and 104 were skipped; the other rows of the count table match too.
- 742 x 2.27 x 1.45 x 0.508 / 60 = 20.7 minutes. Lowest pair with no CI factor: 13.1 minutes.
- Even with the 121 tests of change request 1 left out, it is 17.3 minutes, or 10.9 at the lowest pair with no CI factor.

**Design facts checked in code**

- `uiLogin`, `loginThenIsolate`, `registerAndLogin`, both guards and README behave as described.
- The marker `helio.signedIn` is read only by the landing page, and is written by any app boot that finds a session.
- `goto("/")` outside the landing and sign-in specs: only hel2094. D5 is right.
- The backend writes one `auth.login` audit row per password sign-in, so D9 is right.

### Stated selection criterion

"The owner's limit for going on was 5 minutes." (proposal.md). For what switches: "At a call site whose next page action is always its own `page.goto`" and "Not done where anything reads the open page first, where the test measures a warm load, or where a wrapper serves mixed callers" (design.md D6).

### Verdict: REFUTE

### Change Requests

1. **121 of the 846 "blank page" tests (34 call sites) are covered by no decision and no task.**
   - These sites call `registerAndLogin(...)` without `isolate`, then call `isolateLivePage(page)` or `page.goto("about:blank")` on their own line. Examples: `hel1583-mobile-dashboard.spec.ts:78` (17 tests), `support/hel1656-pull-to-refresh.ts:28` (15), `hel1681-refresh-control.spec.ts:53` (14), `hel1692-table-header-touch-scroll.spec.ts:81` (8), `hel1738-refresh-during-first-load.spec.ts:123` (7).
   - D3 switches only the `isolate` / `waitForShell` flags "with no edit at the call site". Task 2.1 covers only the "goto-next" sites. call-sites.txt lists these 34 under "blank" with nothing to tell them apart, so an executor will take them as done.
   - They are part of ticket step 2, and the 742 tests and 21 minutes count them.
   - Fix: add a decision and a task for these sites (pass `isolate: true` and drop the separate call, or leave the site and list it with a reason). Some do work between the two calls (`seedTypeStyle` in hel813, `setPref` in hel1572, listeners in hel1260), so read each one. Mark them separately in call-sites.txt. The full list is in `.concertino/scratch/HEL-2300/skeptic-split.txt` (made by `skeptic-split.cjs`, which reuses `count.cjs`).

2. **D4 is wrong about hel1715.** It says four hel1715 sites have `isolate` and pass `form: true`. None has the flag: `hel1715-email-verification.spec.ts:104,161` and `hel1715-email-verification-states.spec.ts:79,135` call `isolateLivePage` separately (same mix-up as request 1). Under D3 they keep the form with no edit. Correct the text, and say that request 1's edit must not touch them.

3. **"Every changed test is run" cannot be met as written, and would look met.** 104 of the tests the shared helper changes are skipped by default: the hel2043 grid needs `HELIO_REFRESH_MATRIX=1`, and `hel1575-switch-measurement` needs `HEL1575_MEASURE=1`. A normal run reports them as skipped and passes, and no CI job sets either variable. The helper may also reach files outside the `dev` project (`*.regression.spec.ts`, quarantined specs, `@prod-build` tests), which call-sites.txt does not cover because it is built from the `dev` list.
   - Fix: in Verification and task 3.2, state how the set of changed tests is worked out, which opt-in tests are run with their variable (at least one pass), and which are not run and why. runs.md must give expected, passed and skipped counts, so a skip is never read as a pass.

### Non-blocking notes

- D2: "the jar gained the session cookie ... compare by name" cannot fail when the jar already holds a cookie of that name. Compare the jar's value with the one in Set-Cookie in memory, and print neither.
- hel2042 and `support/hel2043-proposal-card.ts` seed data BEFORE signing in. There the form's `/home` load ran against real data (auto-select, recent visits, layout repair). D5 and D8 name only the marker and the module cache. Read those sites for assertions that could now pass because nothing happened.
- D7: `cell.ts` already signs in over `request`. Replace that sign-in; adding the helper beside it writes two "Signed in" rows. Update README lines 201-206, which say the guards avoid that row.
- proposal.md: "About 1,380 browser tests sign in through the form and then leave the page it lands on" is not true; 265 of them use the open page.
- step1-measurement.md: "range 17 to 34" uses the median ratios (1.336 and 1.533), not the 1.40 and 1.51 quoted above it. Those give 18 to 33.
- `patch.diff` holds only half of the probe's change; `auth.ts` is missing from it.
- Disclosure: I re-ran `ci.py`, which rewrites `ci-a.json` and `ci-b.json` in the scratch folder. Same inputs, and the file sizes did not change. I ran no browser test.
