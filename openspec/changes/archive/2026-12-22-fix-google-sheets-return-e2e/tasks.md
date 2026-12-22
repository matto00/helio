## Standing Constraints

- [C1] Any wait added for the Google round trip carries an explicit bound derived from the measured CI/local timeline (root-cause.md); it never inherits the 120/180 s test timeout.
- [C2] CI proof reruns are labelled PROOF in the PR with run ids, separate from the C11 one-rerun flake allowance; a run counts only if every hel514 test in it is green.

## 1. Reproduce (red first)

- [x] 1.1 Lane setup: `cd frontend && nice -n 19 npm ci`; lane DB `helio_hel2233`; start servers with DATABASE_URL in the same command
- [x] 1.2 Run the three hel514 spec files on the unchanged base at 2 workers with `--repeat-each` and trace on; runner saves output
- [x] 1.3 If green locally, repeat under bounded CPU contention (stopped by exact PID); if still green, say so in the PR
- [x] 1.4 Download the failing CI jobs' playwright-report artifacts (jobs 157738970097, 157738970537, 157669653682, 157351110388) into lane scratch
- [x] 1.5 Commit the red run's verbatim output as `.txt` under the change dir before any fix

## 2. Root cause (probe-confirmed)

- [x] 2.1 Record the D2 timeline (click, start, 302, /home load, navigate, dialog, status GET) vs the in-trace goto baseline
- [x] 2.2 Read targeted lines of /tmp/frontend.log and /tmp/backend.log in the artifacts for Vite reloads and 429/non-2xx (H4)
- [x] 2.3 Decide H1/H2/H3/H4 per design D2 in `root-cause.md`, explaining connector-list :45, :87, return :49, return :48 phone
- [x] 2.4 Mutation probe showing the old spec/code is timing-sensitive (supports, does not replace, the timeline)

### Frontend

- [x] 3.1 N/A (H2 refuted, root-cause.md) H2 only: fix the product (`useOAuthReturn.ts` / `googleSheetsReturnState.ts` / grant panel) after a red-first jest test
- [x] 3.2 N/A (H2 refuted) H2 only: add a MODIFIED delta for "Grant handoff and return" if spec-level behaviour changes, and drop `skip_specs`
- [x] 3.3 N/A (H4 refuted) H4 only: fix the environment cause with evidence the reload/429 no longer occurs

### Tests

- [x] 4.1 H1: add `connectAndReturn` (landing wait armed before the click, measured BOUND) to `e2e/support/hel514Sheets.ts`
- [x] 4.2 H1: use it at connector-list :43, :82, :142 and return :44; leave form :34 and return :117 (no round trip) as they are
- [x] 4.3 N/A (H3 refuted) H3: remove the time dependence with a fixed-clock red-first test
- [x] 4.4 Mutation red on the old spec/code, green on the fix; full hel514 spec files green locally (repeat-each)
- [x] 4.5 Keep every touched file under ~400 lines; lint, typecheck, prettier clean on changed files
- [x] 4.6 Record the changed line ranges in useOAuthReturn.ts (or "untouched") and the hel514 spec/helper files for PR #1554

### Delivery (orchestrator)

- [ ] 5.1 Three consecutive CI runs on the final head with every hel514 test green (D4), run ids labelled PROOF in the PR
- [ ] 5.2 PR body carries the #1554 line ranges (D5)
