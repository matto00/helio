## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed on 187364658da9ffd1a4fd872da16bab0d70a5edeb plus the uncommitted change folder. `prior-reports.sh`: count=1, read in full.

### What I verified (with evidence)

Holds:
- `ticket.md` carries the owner's current text: a diff against `linear-ticket.md` shows only two added headings. The four "Checked after the merge" items match design "After the merge".
- Attempt records on two real reruns (52413974084, 52409215415), read with `attempts/<n>/jobs?per_page=100`: a failed leg in attempt 1 (`e2e (10)`, `e2e (7)`) is `success` in attempt 2 under the same name. Jobs that were not rerun are carried over with their old start time and conclusion. So D6's event rule and D4's "latest attempt's `nightly-result`" both work, also after "re-run failed jobs".
- D4/D6 limits now fit the measured read times. The reused client accepts `timeoutMs` and `budgetMs` as arguments. It retries anonymously on 403, and D3.4 turns that into a stop.
- Secret isolation: one job, guarded by ref and event, no test code, findings travel as files, no permission growth. Sound for a public repository.
- The release check reads a job result for the exact commit; skipped, running, red and unreadable all refuse. Older commits pass, and the job name is pinned.
- D1 against the ledger: the exclusions match what the ledger says was replaced or was pictures only. `hel1665` confirms that the 605-613 band guarded a sentence that is gone.

Does not hold:
- **Six of the copies that come back skip themselves at run time.**
  - `e2e/support/modalScrollExtent/suite.ts:41` skips a group with no dialog at that width. All three `dashboard-dialogs` cases (`panel-inspect`, `output-picker`, `ask-drawer`) are `desktopOnly`, so 375 light, 390 light and 390 dark skip. The ledger says so too ("Where a row reads 0.1 s the CI run skipped it").
  - `e2e/hel1759-popover-keyboard-focus.spec.ts:134`, `:200` and `:316` skip on a phone, so "phone light" adds three more.
  - `scripts/check-e2e-slow-results.mjs` fails on any skip. I ran its `evaluate` with 6 skipped: "6 test(s) skipped". Control with 0 skipped: no problem reported.
- **`decide`'s "still running" rule matches the run that is asking.** See change request 2.

### Stated selection criterion

none stated

### Prior change requests

- skeptic-design-1.md #1: "**BLOCKING. `gather` cannot finish with the reads as designed (D4, D6).**"
  - "read each attempt with `runs/<id>/attempts/<n>/jobs` (or `per_page=30` with paging), not `filter=all&per_page=100`" — RESOLVED (D6, "Jobs are read per attempt")
  - "give this client its own time budget, a small fixed concurrency (for example 4), and a `timeout-minutes` on the job that is above that budget; restate requests and minutes" — RESOLVED (D4: 20 s, 8 minutes, 4 at a time; D3.4: 15 minutes; D6 cost line)
  - "require the PR proof (D10.3) to read annotations of real failed jobs with `access: token`. [...] If it says `anonymous`, stop and ask (C2)." — RESOLVED (D3.4)
- skeptic-design-1.md #2: "**BLOCKING. A red night can end without a ticket (D3.5, D7).**"
  - "write the red-night finding first and upload it with `if: always()`. If the file is missing or unreadable and `nightly-result` is `failure`, `tickets` still opens or updates the ticket with the run link and \"the details could not be read\"." — RESOLVED (D3.4, D3.5, spec scenario "Details unreadable")
  - "on a skipped night, `gather` takes the commit's existing red result as the finding, with that run's night mark." — RESOLVED (D3.4; D7 dates the mark by the red run; spec scenario "Ticket could not be filed on the red night")
  - "Add a selftest case for each." — RESOLVED (both are spec scenarios, and D9 covers the scenarios of the three specs)
- skeptic-design-1.md #3: "**BLOCKING (small). D1 leaves out `hel1749` for a reason that is not true for the theme.** [...] Fix: `cells([\"light\"], [\"dark\"])` on those two tests. Leave out only the per-width page loads." — RESOLVED (D1: "its dark theme comes back on the fragment test and the geometry test")

### Criterion drift

Unchanged. Round 1 also recorded "none stated"; no approach was swapped.

### Verdict: REFUTE

All earlier requests are met and the structure is sound. Two rules, followed as written, still give the wrong result. Each fix is a sentence or two.

### Change Requests

1. **BLOCKING. `decide` as written skips every scheduled night (D3.1, and the spec's skip requirement).** The rule answers `false` when "this commit already has a nightly run that is still running". The asking run is itself a schedule run of `e2e-slow.yml` on `main`, on that commit, in progress. No proof before the merge would show it: pull requests and manual starts answer `true` without the rule, and a selftest written from this text need not contain the asking run. After the merge the nightly run would silently do nothing.
   Smallest fix: "Only runs other than this one (`GITHUB_RUN_ID`) count" in D3.1, "another nightly run" in the spec, and a selftest case whose run list holds the asking run and must answer `true`.

2. **BLOCKING (small). D1 and D2 contradict each other: the nightly set would always be red.** D1 brings back every dialog-scroll copy and every "One theme" row. D2 keeps the guard that fails a leg on any skipped test. The six cells above skip by design. The PR's own nightly run would catch it, but the plan doesn't say which side gives way, and loosening the guard would be the wrong one.
   Smallest fix, in D1/D2: a cell that would skip itself is not registered in the nightly run (filter it out before `test()` in nightly mode, leaving the pull-request titles as they are). List the six in `nightly-cells.md` as "not, because it never ran". The guard stays unchanged. Task 3.4 runs the guard on each local leg's report.

### Non-blocking notes

- D3.1: let `decide` on a pull request also compute and print the answer a schedule would get, while still returning `true`. That exercises its real reads with the job token before the merge.
- D3.4/D4: if the two `gather` steps each create a client with an 8 minute budget, the sum passes the 15 minute job limit. The red step is small, so give it a smaller budget.
- D6 counts reruns of one run only. A red night followed by a green manual start on the same commit is also "failed, then passed on the same commit". It is rare; say in the docs that it isn't counted.
- D7: a red night whose ticket failed because Linear was down is lost if `main` moves before the next start and that run is green. The run stays red and "re-run failed jobs" still files it. One line in the docs is enough.
- D7: Linear leaves archived issues out of a query by default. Include them when looking for closed tickets with the marker.
