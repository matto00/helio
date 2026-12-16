## Evaluation Report — Cycle 3 (evaluation-3.md)

Reviewed `baaa787767730b5da3c7efa7a273f02d73d1a89a` (diff from cycle 2: `d6cc0fa52..HEAD`). origin/main is still `a0e7e124d`.

The blank-password fix is right and the race the skeptic found is closed. But the new wait helper opened a second race in a
neighbouring spec, and the full backend run failed on it. The product code behaves correctly; the remaining work is small.

### Gates

| Gate | Result |
| --- | --- |
| Backend, 8 shards, all 1173 suites | **1 failed**, 13374 passed, 16 canceled (opt-in measurements) |
| jest, root + frontend | 1377 + 12863 passed |
| lint, typecheck, format:check, frontend build | clean |
| 13 repo check scripts | exit 0 |
| e2e `hel1716`, `hel1715`, `auth-cookie` | 46 passed |

The failure, in shard 1:

```
PasswordResetConfirmRoutesSpec, "The notice after a reset should be one email without a token, ... and be recorded in the
audit log": 13 was not equal to 14 (PasswordResetConfirmRoutesSpec.scala:215)
```

I then ran that spec alone 12 times: all green. So it failed in 1 of 13 runs, and the 12 alone may not show it as often as a
loaded full run does. sbt's report of the failure:
`/home/matt/Development/helio/.concertino/scratch/HEL-1716/eval3-confirm-fail.xml`.

### The skeptic's change requests

1. **Blank password: resolved.** Sign-up and reset now share the rule in `RequestValidation.passwordProblem`, and the page
   refuses it locally. The test covers the 400, the unspent link, the live session, the old password and a later real reset.
   Both red runs are committed and fail for the stated reason (200 instead of 400; no alert on the page).
2. **Race in `PasswordResetRequestRoutesSpec`: resolved for that spec.** Twelve recorded runs are green, 13 tests each. It
   also passed in my full run. The request to check the other specs is not met: see CR 1.

### `InFlightJobs`

- **Count released: yes.** A synchronous throw decrements and rethrows; success and failure both decrement in `onComplete`.
  A job whose future never completes would stay counted, but a send has a 12 s deadline and nothing in production reads the count.
- **Answer independent of the job: yes.** `track` adds one atomic increment and a callback; it awaits nothing. The timing
  spec passes with the accounts table locked and with a sender that never answers.
- **Nested sign-up jobs: no gap.** The inner send is counted before the outer job completes.
- **Justified in production: only partly.** Counting at the two call sites is cheap and has to live there. `awaitIdle`, a
  `Thread.sleep` polling loop, is called only by tests, and `count` is called by nothing. See CR 2.

### Phase 1: Spec Review — PASS
Issues: none in the product. Task 3.6 (full gates) stays open.

### Phase 2: Code Review — FAIL
Issues: a failing, timing-dependent test (CR 1); unused and test-only code in a production class (CR 2).

### Phase 3: UI Review — PASS
Issues: none. The new page text and the blank-password message are covered by jest; I did not view them in the browser this cycle.

### Overall: FAIL

### Change Requests

1. **Remove the audit race that the new `settle()` opened.**
   - Cause: `AuditService.record` writes its row in a background future that nobody awaits. `settle()` used to sleep 400 ms,
     which hid that. It now returns at once when no email job is running, and after `confirm` none is. The test then counts
     `audit_events` before the row is there.
   - Fix in `PasswordResetConfirmRoutesSpec.scala:205-215`: poll, with a bound of a few seconds, until the count reaches
     `auditBefore + 1`, then assert it is exactly that.
   - Check every other `settle()` that precedes an assertion on something other than a tracked email job.
     `EmailVerificationConfirmRoutesSpec.scala:173-175` reads audit rows the same way. It asserts that a token is absent, so
     it cannot fail from this, but it may now look before the last rows exist and prove less. Wait for the expected rows there too.
   - Evidence: show it deterministically. Delay the audit write in the test (for example an `AuditEventRepository` whose
     `append` waits 300 ms): the current test must go red and the fixed one green. Repeated green runs alone are weak
     evidence here, as my 12 show.
2. **Keep only the counter in `InFlightJobs`.** Move the `awaitIdle` polling loop into the test support trait, built on
   `InFlightJobs.count`. That gives `count` its caller and takes the sleeping loop out of production code.

### Non-blocking Suggestions
- The 12 green-run files add about 485 KB, mostly Flyway and Postgres log lines. One file with the 12 result lines would do.
- `InFlightJobs.track` registers its decrement before the caller's own `failed.foreach(log.warn)`, so a waiter can see "idle"
  just before that WARN is written. `PasswordResetLogSpec` is safe because it waits a further 600 ms.

### Critical Path (final cycle)

This was cycle 3 of 3.

1. CR 1 is what blocks: as it stands, CI can fail on this spec at random.
2. CR 2 is a small move in the same test helper and fits in the same commit.

Recommendation: allow one extra round limited to these two items. Neither changes the behaviour of the reset. Re-run the auth
packages plus the deterministic proof, and repeat the full backend suite only if main has moved.

For the owner, unchanged: access tokens and MCP connections survive a reset (design D6).
