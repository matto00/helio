## Why

`e2e/hel1819-form-live-region-gap.spec.ts:201` fails intermittently in CI (4 times on 2026-12-12/13, each green on
rerun) with an empty status region. The CI trace of the first failure (run 49032421961, job 150819314394) shows the
cause is not a render race: the test's own submit was refused with `429 {"message":"Rate limit exceeded"}`
(`Retry-After: 19`). All three page-driven tests in the file run as ONE `owner` session user, whose context issued
125 charged `/api` requests inside one limiter window (seeding, seven `openStack` page loads at ~17 requests each,
the submit and the afterAll cleanup), past the
backend's per-user limit of 120 per 60 s (`RATE_LIMIT_REQUESTS_PER_WINDOW`, HEL-495). Whether the submit lands inside
the exhausted fixed window depends on runner speed, hence the intermittency. The product behaved correctly: the
refused submit set no status and put its error in the alert region.

## What Changes

- Prove the cause on every CI failure we can still read (all four), not only the first, and reproduce it locally
  red (deterministically or at a measured high rate) before any fix.
- Fix the test so its submit is not charged to a session user already near its rate budget, following the HEL-1620
  precedent (`e2e/support/apiRequestCounter.ts`: one fresh user per heavy test, a worst-window guard, zero 429s).
- Make a future 429 fail loudly with its cause (alert text / request status), not as an empty status region.
- No product change unless the probe finds the product dropping a status a real user would miss (design D3).

## Capabilities

### New Capabilities

### Modified Capabilities

None: test-only change, no requirement changes (`skip_specs: true`).

## Non-goals

- Raising or waiving the backend rate limit for tests.
- Lengthening any timeout.
- Reducing per-page-load request counts in the product (a separate concern; raise follow-up triage if found).

## Impact

`e2e/hel1819-form-live-region-gap.spec.ts` (and, if needed, a new split spec file); no frontend or backend code.
The C11 candidate-flake line for this test becomes obsolete.
