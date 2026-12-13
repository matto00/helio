## HEL-2109: root cause of the empty status message in hel1819-form-live-region-gap:201

**Root cause.** Not a render race. The test's own `POST /api/panels/:id/submit` was refused `429 Rate limit exceeded`
by the backend's per-user `/api` limiter (120 requests per 60 s, HEL-495). The file's page-driving tests all ran as ONE
`owner` session user, whose context issued 125-132 charged requests in a window (seeding, seven dashboard loads at
~17 requests each, the submit, the afterAll cleanup). All four CI failures show it: the CI trace of each (run 49032421961,
PR #1443 attempt 1, PR #1445 attempt 1, run 49053094522 attempt 1) has the submit at 429 and `Rate limit exceeded` in the
alert region next to the empty status region (evidence: `probe-ci.txt`). The product behaves correctly (status is set only on success).

**Fix (test only).** Every test now runs as its own fresh principal (`e2e/support/formStackFixture.ts`) guarded by the HEL-1830
context counter from before its first call through cleanup (max 60 s window <= 90, zero 429s, asserted per principal). The real
submit's response is asserted 2xx before the status text, so a 429 would name itself. Cleanup now also deletes the pipeline
(the old afterAll left it and its Output behind and the chart-source delete was a 409 every run) and asserts every delete is 2xx.

**Evidence.** Red (guard on the unmodified layout): owner 118-119 requests in one window, 3/3 repeats red. Green: 12/12 tests (3 repeats)
and 20/20 (5 repeats under 3 `nice`d CPU loaders); worst principal 66, no 429. See `evidence/red-guard.txt`, `evidence/green-guard.txt`.

**C11 candidate-flake list.** The line for `hel1819-form-live-region-gap:201` is obsolete after this fix; the driver removes it.

**Out of scope, for follow-up triage.** Each dashboard load fetches each form's source schema twice (4 `GET /api/data-sources/:id/schema` per
load for 2 forms; 12 per 3-width gap test), which is the largest single contributor to the per-page request count.
