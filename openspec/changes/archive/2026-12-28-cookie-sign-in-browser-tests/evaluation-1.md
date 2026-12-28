## Evaluation Report — EVAL_CYCLES=0 (evaluation-1.md)

Reviewed commit: 485ca4030b63aadd3cbaad9f1d500c3a4a8cdc22, against base cc598434d.

### Phase 1: Spec Review — PASS

Issues: none blocking.

- **Owner rule, form kept.** I searched all 242 spec files that hold a changed test for sign-in, sign-out, session, password and
  user-switch wording. The only sign-out tests on a switched path are the two in `hel1575-dashboard-tabs-warm-and-palette-warm-cache`,
  and both pass `form: true`. `hel1562` passes `form: true`; `hel1634`, `hel1715`, `hel1716`, `hel1577`, `hel1923`, `hel2161`, `hel1010` and
  `auth-cookie-migration` are not in the changed set. The user-switch test in `hel514-google-sheets-return` and the
  new-device tests in `hel1572` still use the form.
- **No shortcut in the backend.** The diff touches only `e2e/**` and this change directory.
- **Titles.** `titles-base.txt` and `titles-final.txt` are byte-identical, 1,769 lines.
- **Assertions and limits.** I filtered every changed line for assertions, timeouts, skips and test names. The only hits are five removed
  `goto("about:blank")` calls (the helper does it now) and the contrast guard's own status check (the helper makes the same check).
- **C1 to C6** hold. `focus-presence-guard`, `shard-weights.tsv` and the files HEL-2308 edits have no diff.
- **Open until the PR:** "passes on several CI runs" and the real CI saving.

### Phase 2: Code Review — PASS

Issues: none blocking.

**Evidence judged**

- All 31 gate records match their logs by hash. My own count from the 30 JSON reports, joined to `changed-tests.txt`, gives 1,042
  passed / 0 failed / 107 skipped and 1,142 / 2 / 5, with no changed test missing and none retried. This agrees with `runs.md`.
- The passes ran at ab81d1b58. The only later test-code change is the focus guard going back to base, and it was run again.
- The commit hook ran in full on 355c14389 (1,432 root and 14,223 frontend Jest tests passed). 485ca4030 changes only a report file.
- Run fresh by me on 485ca4030: `check:e2e-types`, `eslint e2e --max-warnings 0`, `prettier --check`. All clean.
- The two pass 2 failures: the base and changed logs each show 25 passed, 2 failed, in the same two spec files. In `hel1665` the failing
  variant differs (mono on base, serif on the changed tree). So the fault exists without this change; its cause is still not known.

**New probes** (scratch checkout `probe/`, helper restored afterwards)

1. *Do the tests notice a signed-out app?* The helper was changed so that API seeding works but the page's `/api/auth/me` answers 401. Over 103
   tests in the risky files (seeded before sign-in, flashes and cached preferences, negative assertions): 88 failed, 10 skipped (opt-in),
   5 passed. The five are accounted for: four sign in through the form, and `hel1572 ... no-flash:110` replaces that same route
   itself. No test in this sample passes because nothing happened. Log: `reports/eval-vacuous2.log`.
2. *Repeat pass with the unmodified helper*, short waits (5 s): 90 passed, 10 skipped, 0 failed. Log: `reports/eval-vacuous.log`. This was
   meant to be probe 1, but the fault had not been written, so it counts only as an extra pass.

**Traced by reading**

- *Seeded before sign-in (D8a), all `hel2043-*` specs and `hel2042`.* Both the old and the new path reach the test's first page by a full
  load, so only browser storage and server state could differ. Each absence check on app content comes after the same text, or the
  applied state, was shown on that screen, or is followed by a positive check on it. The recent-visit row is excluded by the selectors
  in `hel2043-proposal-card-refresh:55`. The gap that `left-out.md` states ("not every `toHaveCount(0)` ... traced") is closed by this reading.
- *Flashes and cached preferences (`hel1572`).* The cached case fills the cache with its own load before it measures. The negative control has
  an empty cache instead of a cached default; neither could hold the serif value.
- *Back and forward* (`hel1684`, `hel1733`, `hel519`): each test builds its own history first and never goes back to the sign-in page.
- *Audit rows* (`hel2047`): "Signed in" is still written, by the same endpoint.
- *Helper failure paths*: status, wrong user, no cookie and cookie not taken each throw their own message; the saved red runs show all of them, and
  no message holds a cookie value.

### Phase 3: UI Review — N/A

Test code only.

### Overall: PASS

### Change Requests

None.

### Non-blocking Suggestions

- `proposal.md` still says "The focus and contrast guards use the helper instead of their own copy." Only the contrast guard does. Correct the line
  before delivery, and do not carry "the two guards use it" from commit ab81d1b58 into the squash message or the PR text.
- "1,149 tests now sign in by cookie" is slightly high: the phone variants of the `hel1759` actions-menu tests are in the list but keep the form, as
  the header of `changed-tests.txt` says. Use "about 1,145" in the PR.
- `left-out.md` says about 100 sites on the form were not read one by one. Say so in the PR: step 3 of the ticket is done for the plain
  swaps, not for every file.
- `loginThenIsolate` now only calls `signInWithCookie`, so there are two names for one action. Keeping it avoided about 28 edits; new specs should use
  `signInWithCookie`, and the README could say so.
- `net::ERR_INSUFFICIENT_RESOURCES` in `hel1661` and `hel1665` is not caused here, but watch those two files on the CI runs.
