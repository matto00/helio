## Standing Constraints

- [C1] Every Playwright run and start-servers.sh call exports the lane DATABASE_URL (helio_hel2184, in the form e2e/support/db.cjs accepts; it strips `jdbc:`) and DB_USER in the same command; db.cjs psql() throws without them.
- [C2] The red scaled timeout T is fixed by the rule in design.md D3 before any spec edit and is never re-tuned; if the current :145 does not fail at T, escalate.
- Run `cd frontend && nice -n 19 npm ci` before any e2e run. At most 2 Playwright workers in total, everything under `nice -n 19`, Bash timeout 600000.
- Red run committed as raw runner output (.txt) before any spec edit. No product code. Separate Write/Edit calls per file. No output redirected into the change dir except verbatim runner output.
- Stop servers with stop-servers.sh; full lane constraints in /home/matt/Development/helio/.concertino/scratch/HEL-2184/lane-constraints.txt.

## 1. Measure

- [x] 1.1 Lane DB `helio_hel2184`, `cd frontend && nice -n 19 npm ci`, servers via start-servers.sh with DATABASE_URL and DB_USER in the same command; verify by the health endpoint.
- [x] 1.2 Write `step-breakdown.txt` (derived summary, via Write, citing job ids) from the M-line timestamps of main run 50858558617 attempts 1 (job 156973962385) and 2 (job 157010731153), read with `gh api --allow-escape-sequences .../actions/jobs/<id>/logs | grep` (without the flag it prints only a refusal line), plus passing main run 50115181706; account for the last-M-line-to-timeout window; add a supplementary local `--trace on` per-request summary. Verify no single request or render dominates (if one does: stop and report a product finding).
- [x] 1.3 Run the full spec file at the default timeout 3 times; save each raw output verbatim as `before-default-run{1,2,3}.txt`; record the :145 durations.
- [x] 1.4 Compute T by the D3 rule, write the "Measured T" line into design.md, then run `--timeout=T --grep "source detail panel"` on the current file and save the raw output as `red-scaled-timeout.txt`. Verify the current :145 fails at both viewports; if not, stop and escalate. Commit 1.2-1.4 before any spec edit.

## 2. Implement

- [x] 2.1 Split :145 per theme (D1) and set the theme by init script before login, dropping the throwaway `/sources` visit (D2); keep every `near`/`expect` and every `M|` label. Verify by diffing the set of `M|` labels logged before and after (same set) and by a before/after count of `near(` and `expect` calls in the :145 body (same per theme).
- [x] 2.2 Verify the file stays under about 400 lines (`wc -l`), and eslint, prettier and typecheck pass on the changed file.

## 3. Verify

- [x] 3.1 Green: `--timeout=T --grep "source detail panel"` (all four split tests pass) and the full file at default timeout (all pass, durations recorded); save raw output as `green-scaled-timeout.txt` and `after-default-timings.txt`. No `test.slow()`/`test.setTimeout` on the split tests; if a split test fails at T, do not re-tune T or repeat the run: stop and escalate with the durations (D3.5).
- [x] 3.2 Mutations, each reverted after: (a) change one expected gap (`near(restActions, 12)` -> 20) and confirm it goes red at both viewports; (b) change `near(sqlActions, restActions)` to `near(sqlActions, restActions + 3)` and confirm it goes red while both `near(x, 12)` checks still pass. Mutation runs use the default timeout with `--grep "source detail panel"`. Save raw output as `mutation-a.txt` and `mutation-b.txt`.
- [ ] 3.3 After the PR's CI runs: report the four split-test timings from the e2e leg; apply D4 (any > 20 s or any failure goes to the orchestrator).
