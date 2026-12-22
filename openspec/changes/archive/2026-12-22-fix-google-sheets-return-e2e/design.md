## Context

The failing tests click "Connect Google Sheets" on the Add source form at `/sources`, then expect the form back after the
stubbed Google round trip (stubbed in `e2e/support/hel514Sheets.ts` `stubGoogle`):

1. `useGoogleSheetsGrant.connect` saves the values record (sessionStorage `helio.googleSheets.return`,
   `googleSheetsReturnState.ts`) and calls `redirectToGoogle` (a full-page navigation).
2. `https://accounts.google.com/**` is answered 302 to `/home?googleSheets=connected` (a fresh page load).
3. `useOAuthReturn` (`App.tsx:91`) waits for `userId`, takes the record, toasts, and `navigate(record.returnPath)`
   to `/sources`; the redux `addSourceReopen` state reopens the modal with the saved values.
4. `GoogleSheetsGrantPanel.tsx:62` renders "Google Sheets is connected." once the stubbed status GET answers.

CI signatures (main runs 51084778537, 51064693873, 50969486267; failing hel514 jobs 157738970097 = shard 6,
connector-list; 157738970537 = shard 9, return; 157669653682 = shard 6. Job 157351110154 is the listed hel588 flake,
not this bug):
- connector-list :45 (`Google Sheets is connected.` not found) and :87 (list-failed alert; call log "waiting for
  .../home?googleSheets=connected navigation to finish").
- return :49 desktop ("waiting for https://accounts.google.com/... navigation to finish") and return :48 phone after
  50.9 s (desktop siblings: ~23 s).
- Every spec calls `page.waitForURL(/\/sources/)` right after the click while still on `/sources`; it resolves at once
  (`playwright-core` frame.js returns when the URL already matches). The 5 s default expect timeout applies (no
  `expect` block in `playwright.config.ts`); there is no `navigationTimeout`, so `waitForURL` is bounded only by the
  test timeout (120 s / 180 s).
- The specs exist only since 44cef5165 (00:14Z); four green main runs preceded the first red.

Hypotheses: H1 spec race (assertions not ordered after the round trip; they pass only when it finishes inside 5 s);
H2 product defect (landing, record or reopen); H3 time-dependent input (the driver's hypothesis); H4 environment
(a Vite full reload after dependency re-optimisation drops `addSourceReopen`, or a 429/non-2xx on `/api/auth/*`,
`/api/google-sheets/oauth`, `/api/connectors` leaves `userId` null so the landing is never consumed).

## Goals / Non-Goals

**Goals:**
- A probe-confirmed root cause explaining every CI signature above, with a red run recorded verbatim before the fix.
- The fix at the cause, and three consecutive CI runs with every hel514 test green, desktop and phone.

**Non-Goals:**
- No `retries`, no skip/fixme, no timeout increase as the fix; any new wait carries an explicit measured bound.
- No change to unrelated flaky specs; no backend change unless the probe proves a backend cause.

## Decisions

**D1. Reproduce first, by the cheapest real signal.** Run the three spec files on the unchanged base at 2 workers with
`--repeat-each` (e.g. 10), trace on, lane DB and ports. If green, repeat under a bounded `nice -n 19` CPU load (stopped
by exact PID). If never red locally, say so and use the failing CI jobs' `playwright-report-shard-N` artifacts (traces,
`/tmp/frontend.log`, `/tmp/backend.log`) plus branch CI runs. The red run is saved whole by the runner and committed as
`.txt` before any fix.

**D2. Probe the cause with a measured timeline.** For at least one connector-list and one return-spec CI failure (and
the local red, if any), `root-cause.md` records the timestamps of: the click, the `/oauth/start` answer, the
`accounts.google.com` 302, the `/home` document response and load event, the client `navigate` to `/sources`, the
reopened dialog, and the status GET. It compares the round-trip document load with the same test's own
`page.goto("/sources")` loads in `openSheetsForm` (in-trace baseline).
- H1 holds only if the round trip is within the baseline's range and the 5 s assertion window opened before it finished.
- Materially slower than the baseline, or never completing: H2 or H4, not H1.
- H4: read targeted lines of the two server logs around each failure timestamp for "optimized dependencies ...
  reload" and for 429/non-2xx on the routes above (never an env dump). A hit is H4, with its own fix path.
- H3 needs a named time input shown crossing a boundary.
- `root-cause.md` explains each distinct signature, including why return :48 phone took 50.9 s.
- A mutation probe (e.g. a delay on the stubbed 302) shows the old spec is timing-sensitive; it supports, but does not
  establish, the cause: the timeline does.

**D3. Fix where the cause is.**
- H1: one helper in `e2e/support/hel514Sheets.ts` (e.g. `connectAndReturn(page)`) that ARMS the landing wait before the
  click (`const landed = page.waitForURL(/\?googleSheets=connected/, { timeout: BOUND }); await click; await landed;`,
  or an equivalent `waitForResponse` armed first), then waits for `/sources` and the reopened dialog, each with
  `BOUND`. `BOUND` is derived from D2's measurement (stated in `root-cause.md` and a comment), never the test timeout.
  Call sites: connector-list :43, :82, :142 and return :44 (line numbers on base 92412ad1e). Excluded: form.spec :34
  (real 503, no navigation) and return.spec :117 (Google stubbed as a static page that never returns). The PR says why
  the product is right.
- H2: fix the product (`useOAuthReturn.ts` / `googleSheetsReturnState.ts` / grant panel) after a red-first jest test
  (`useOAuthReturn.test.tsx` or `googleSheetsReturnState.test.ts`); a MODIFIED delta of "Grant handoff and return" in
  `google-sheets-source-ui` if spec-level behaviour changes (then drop `skip_specs`).
- H3: remove the time dependence at its source, with a fixed-clock red-first test.
- H4: fix at the environment cause (e.g. pre-optimised deps in the e2e dev server, or a per-test rate-limit reset via
  the existing test-only hook), with evidence that the reload/429 no longer occurs.
- More than one may hold; each confirmed cause is fixed.

**D4. Proof on CI.** `ci.yml` runs on `push` to main and `pull_request` only (no `workflow_dispatch`). Mechanism: the
PR's own run on the final head, then full-run `gh run rerun <run-id>` of that run (or successive pushes, e.g. a
merge-from-main), until three consecutive runs on the final head each have every hel514 test green. These are PROOF
reruns, labelled as such in the PR with their run ids, and are distinct from the C11 one-rerun-per-failure flake
allowance. "The legs" = every e2e leg running a hel514 file on that head (today shards 6 and 9; the PR may
re-partition). A run whose hel514 tests are all green but whose leg fails on a brief-listed unrelated flake still counts
for this proof; that flake is named, and the normal C11 rerun rule governs the merge. A hel514 failure in any of the
three resets the count.

**D5. #1554 coordination.** The PR body lists the exact changed line ranges in `useOAuthReturn.ts` (or states it is
untouched) and in each hel514 spec / `hel514Sheets.ts`, so PR #1554 can merge main after this.

## Risks / Trade-offs

- Never failing locally: the CI path is slower (~25 min per run).
- A spec-only fix could hide product slowness: D2's baseline comparison is the guard.
- File lengths: specs are 170/182/123 lines; the helper grows a little. Any file grown past ~400 is split.

## Planner Notes

- Self-approved: investigation-first plan with a decision fork, since the cause is unknown at planning time.
- Self-approved: `skip_specs: true` until a product cause changes spec-level behaviour (D3).
- The driver's time-dependence hypothesis is H3, explicitly not the starting point (brief line 5).
- Design gate round 1 (skeptic-design-1.md) REFUTE: revisions 1-4 folded into D2, H4, D3 and D4.
