## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed on 187364658da9ffd1a4fd872da16bab0d70a5edeb plus the uncommitted change folder. `prior-reports.sh`: count=2, both read in full.

### What I verified (with evidence)

- **Ticket.** `ticket.md` matches `linear-ticket.md` by diff, apart from headings and moved driver notes. The four "Checked after the merge" lines are the ones in the design's "After the merge". Every remaining ticket line has a task.
- **Skip rule.** D3.1 now leaves out the asking run, the spec says "another nightly run", and a selftest case holds the asking run. A failed `decide` job gives an empty output, which is not `'false'`, so the tests run.
- **Copies that skip themselves.** `modalScrollExtent/suite.ts:41` and `hel1759-popover-keyboard-focus.spec.ts:134, :200, :316` give exactly the six cells D1 now leaves out. The other runtime skips in `e2e/` are opt-in grids that no nightly cell uses, and the 390/768 gates that open with the variable. The guard stays strict.
- **A leg that hits its time limit still leads to a ticket.** This was the new risk I tried hardest to prove.
  - Such a leg ends as `cancelled`, not `failure` (runs 52175017244 and 52164128964: `e2e (5)` and `e2e (1)` after 25 minutes; both whole runs also read `cancelled`).
  - `nightly-result`, `gather` and `tickets` use `!cancelled()`. That still runs after a timed-out dependency: in canonical/gemma3-snap run 46028007644, a build stopped at its 6 hour limit at 16:19:22 and the test job behind `!cancelled()` started at 16:19:25.
  - `nightly-result` is red "unless every leg succeeded", and D4 reads that job, not the run's conclusion. So the night is red and is reported.
- **Selection.** `@nightly` works with the `dev` project (`grepInvert: /@prod-build/`), `retries` is 0, and CI legs run Playwright with inherited output, so the reporter's line reaches GitHub.
- **Key.** One job, limited by ref and event, no test code, results passed as files, `contents: read` only, structure pinned by a selftest. Sound for a public repository.
- **Release check.** Called before the `DRY_RUN` exit and before any push. Skipped, running, red and unreadable all refuse. A commit from before the check passes. The target is captured once, so a later merge can't slip in.
- **Time limits.** 3 + 5 minutes of reading inside a 15 minute job, 4 at a time. This fits the 1.2-1.4 s a read measured in round 1.

### Stated selection criterion

none stated

### Prior change requests

- skeptic-design-1.md #1: "**BLOCKING. `gather` cannot finish with the reads as designed (D4, D6).**"
  - "read each attempt with `runs/<id>/attempts/<n>/jobs` (or `per_page=30` with paging), not `filter=all&per_page=100`" — RESOLVED (D6, "Jobs are read per attempt")
  - "give this client its own time budget, a small fixed concurrency (for example 4), and a `timeout-minutes` on the job that is above that budget; restate requests and minutes" — RESOLVED (D3.4, D4, D6 cost line)
  - "require the PR proof (D10.3) to read annotations of real failed jobs with `access: token`. [...] If it says `anonymous`, stop and ask (C2)." — RESOLVED (D3.4)
- skeptic-design-1.md #2: "**BLOCKING. A red night can end without a ticket (D3.5, D7).**"
  - "write the red-night finding first and upload it with `if: always()`. If the file is missing or unreadable and `nightly-result` is `failure`, `tickets` still opens or updates the ticket with the run link and \"the details could not be read\"." — RESOLVED (D3.4, D3.5, spec "Details unreadable")
  - "on a skipped night, `gather` takes the commit's existing red result as the finding, with that run's night mark." — RESOLVED (D3.4, D7, spec "Ticket could not be filed on the red night")
  - "Add a selftest case for each." — RESOLVED (D9 covers the scenarios of the three specs)
- skeptic-design-1.md #3: "**BLOCKING (small). D1 leaves out `hel1749` for a reason that is not true for the theme.** [...] Fix: `cells([\"light\"], [\"dark\"])` on those two tests. Leave out only the per-width page loads." — RESOLVED (D1)
- skeptic-design-2.md #1: "**BLOCKING. `decide` as written skips every scheduled night (D3.1, and the spec's skip requirement).** [...] Smallest fix: \"Only runs other than this one (`GITHUB_RUN_ID`) count\" in D3.1, \"another nightly run\" in the spec, and a selftest case whose run list holds the asking run and must answer `true`." — RESOLVED (all three parts: D3.1 "its own run id is left out" and its last sentence; e2e-slow-lane spec)
- skeptic-design-2.md #2: "**BLOCKING (small). D1 and D2 contradict each other: the nightly set would always be red.** [...] Smallest fix, in D1/D2: a cell that would skip itself is not registered in the nightly run [...]. List the six in `nightly-cells.md` as \"not, because it never ran\". The guard stays unchanged. Task 3.4 runs the guard on each local leg's report." — RESOLVED (D1 "they are not registered"; D1's last sentence for the list; D2 "It is run on each local leg's report too")

### Criterion drift

Unchanged. Rounds 1 and 2 also recorded "none stated", and no approach was swapped.

### Verdict: CONFIRM

No blocking finding. The plan would deliver the ticket correctly and safely.

### Non-blocking notes

1. **The ticket job runs for the first time after the merge, from a checkout that holds only `scripts/nightly`.** `results.mjs` imports `scripts/ci-main-reuse/github.mjs`, which is not in that checkout. If `tickets.mjs` or `linear.mjs` imports `results.mjs` even for a constant, every ticket fails, and nothing before the merge shows it. Smallest fix: the planted-failure proof (task 5.1), or one selftest case, runs the ticket step from a temporary folder that holds only `scripts/nightly`.
2. **The download of the result files must not stop the ticket job.** `actions/download-artifact` fails when the file is missing, which is the case the "details could not be read" fallback is for. Smallest fix: `continue-on-error: true` on that step, as `ci.yml` does at `handoff-download`, checked by the structure selftest.
3. **Count a `cancelled` leg as failed.** A leg stopped by its time limit ends as `cancelled`. In "jobs that failed without naming a test", take every leg that is not `success`, with a selftest case. Otherwise the ticket opens but doesn't say which job stopped. D6 needs no change: such a job names no test.
4. **D7, matching an open ticket by title.** Say which title is meant: the test's own title, or the full path with its `describe`. Tests of one group share a title (dialog scroll: size and theme are only in the `describe`). The marker needs the full path. The search in tickets people wrote needs the short one. Log the ticket that suppressed a finding.
5. **D8 reads through `gh api`.** `cut-release.sh` promises that every network call is announced and bounded. Give these calls a time limit and a `step` line, and remove the notes file on a refusal.
