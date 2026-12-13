## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed HEAD db6bf22f6cbcc7a12009e7c09642e990a82f7b97 (the change dir is untracked; artifacts read from disk).

### What I verified (with evidence)

- **The 429 diagnosis holds for failure 1 (run 49032421961, job 150819314394).** Read from the trace
  (`.concertino/scratch/HEL-2109/trace1/2-trace.network`, jq over `resource-snapshot`): `POST /api/panels/9ba6c8b5-.../submit`
  at 22:24:17.930 answered `429`, header `retry-after: 19`, body (resources/a75c7b8c...json) `{"message":"Rate limit exceeded"}`.
  The same context also got `429` on `POST /api/events` and on all four afterAll DELETEs (dashboard and three data
  sources) at 22:24:23.
- **The arithmetic matches the backend limiter.** `InMemoryRateLimiter` is a fixed window that opens on a key's first
  request (lines 29-50). The owner context's first charged request was 22:23:36 (`auth/register` is uncharged), so the
  submit 41 s later gets `Retry-After = 60 - 41 = 19`, which is what the response carries. Excluding register, I count
  125 `/api` entries in the context, and the submit is the 120th. Eight entries are aborted (`-1`), so the trace
  slightly undercounts the server's tally, but the order of magnitude is right. The design's "62 + 60" does not match
  my 66 + 63 per wall-clock minute, which includes register. Wall-clock minutes are not the limiter's window anyway.
  This is a nit, not a defect.
- **The product behaved correctly on the refused submit (D3).** The DOM snapshot in `0-trace.trace` shows
  `<P role="alert" class="form-panel-view__alert">Rate limit exceeded</P>` next to an empty
  `<P role="status" class="form-panel-view__status">`. The CI log (lines 2139-2152) shows `Received string: ""`, and the
  status locator resolved 9 times. So the region was mounted, and its being empty is the correct render. D3's
  test-vs-product decision is honest, and it keeps the right escape hatch: a status lost on a 2xx submit moves the fix
  to the product.
- **Load shape.** The owner context issues about 15 seeding calls (22:23:36-37), then 7 `openStack` page loads at
  about 16-18 `/api` requests each (22:23:42 to 22:24:16): 6 from the two theme gap tests (3 widths each) and 1 from
  the live-region test. Then come the submit and the afterAll deletes. The measurer is a separate principal.
- **Failures 2-4 are not verified by anyone yet.** `ci-150886537532.txt` holds only "run 49053094522 is still in
  progress; logs will be available when it is complete". I have no artifact for PR #1443 or for job 150875728760.
  D1 and task 1.1 correctly make these a probe step that stops the work if any failure is not a 429.
- **Nothing in the plan relaxes the test.** No timeout increases (D5). The plan adds a 2xx assertion on the submit
  response and a zero-429 guard, both stricter. The rate limit is not raised or waived. Giving a test its own user
  removes a cross-test coupling and leaves the HEL-1819 geometry assertions as they were.

### Verdict: REFUTE

The diagnosis and D3 are sound. The fix as specified would leave the cause half in place, and its guard could pass
while the real per-user budget is still exceeded.

### Change Requests

1. **The guard must be per principal, not per test, and the owner principal must fit too (D4, tasks 3.1 and 4.1).**
   The limiter is keyed by session user. Moving only the live-region test to a fresh user still leaves the owner with
   about 15 seeding calls, plus 6 page loads at about 17 each (about 102), plus 4 cleanup DELETEs: about 121 requests.
   In the CI trace, all of these fall inside one 60 s window (22:23:36 to 22:24:23). That is still at or over the 120
   limit and far over `MAX_WINDOW_TARGET` (90). A per-test counter would show each gap test at about 51 and pass.
   Revise D4 and 3.1 to say three things:
   - Measure each principal with a context-scoped counter (`attachContextApiCounter`, HEL-1830). It must be attached
     before seeding and cover everything through afterAll cleanup.
   - Assert that every principal stays within worst window <= `MAX_WINDOW_TARGET` with zero 429s.
   - Redistribute the two theme gap tests as needed to meet that. For example: a seeding-only owner, plus one fresh
     user per heavy test.
2. **Specify the fresh user's identity for the live-region test (and for any gap tests that move).** There are two
   options, and the choice changes what the test covers:
   - The fresh user seeds and owns its own dashboard and form, which keeps the original owner-submit semantics.
   - It is an `editor` grantee on the shared dashboard. That makes it a non-owner submit (HEL-1784 path: no `seq`,
     different error masking). If this option is chosen, state why the test still covers what HEL-1819 asserted.
   As written, "its own fresh session user" can be built either way.
3. **Red must come from the unmodified layout's natural traffic (D2, task 2.1).** The deterministic red is the
   per-principal guard measuring the current shared-owner layout over its target. That count does not depend on runner
   speed. A test-side pre-load that burns the budget is allowed only as supplementary evidence. A red you induced
   yourself goes green once the test moves to another user, whatever the real cause is, so it does not prove the fix.
4. **Cover the afterAll cleanup.** The trace shows all four cleanup DELETEs refused with 429, and the current code
   ignores their status, so the run leaks its dashboard and sources. Plan the cleanup to run within the guarded
   budget, and assert or log the status of each cleanup call so a refused delete is visible.
5. **Add a task for the fourth acceptance criterion.** The PR must state that the C11 candidate-flake line for this
   test is obsolete. It is mentioned in proposal.md Impact, but no task covers it.

### Non-blocking notes

- tasks.md has an empty `## Standing Constraints` heading. Fill it or remove it.
- Each dashboard load fetches `/api/data-sources/:id/schema` 4 times for 2 form sources, so every source is read
  twice per load. Per the proposal's non-goal, raise this as follow-up triage (ESCALATION) rather than fixing it here.
- Correct the "62 + 60" figures to the measured counts, or say how they were counted.
- When asserting the submit status, register `waitForResponse` before the click. Mark the `page.route`-fulfilled 400
  submit as uncharged (`markFulfilled`) in the counter.
