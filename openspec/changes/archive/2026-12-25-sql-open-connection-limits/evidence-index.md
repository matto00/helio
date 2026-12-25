# Evidence index

Paths are under `.concertino/runs/HEL-2264/evidence/` in the main checkout unless they start with `red-run/`.

## Red first

`red-run/red.txt` (also `red.txt`): 15 cases, 15 failed, on unchanged production code. After that run the specs' one seam
(`SqlStepSpecSupport.caps` and `holder`) gained the step limit it could not name before. Two cases were added or rewritten
after it, and each has its red from a mutation below: the connection test whose rollback gets no answer
(`no-step-test-cleanup`), and the cancel connection's directory login (`cancel-login-old-limit`; its first form, a slow
second login, passed without the fix on this machine, so it now keeps the login helper pool busy instead).

## Green

- `green-new-specs.txt`: 35 cases in 5 suites, 0 failed, 51.7 s of test run (54 s elapsed).
- `full-suite/*.txt`: seven shards, 1450 suites, 15612 cases, 0 failed, 26 canceled (gated cases).
- `p6/p6.txt`: the running lane backend.

## Mutations (`mutations/<name>.diff` and `.txt`)

| Name | Spec that goes red | Failed / run |
| --- | --- | --- |
| no-step-setup | SqlStepLimitReadSpec | 1/7 |
| no-step-result-close | SqlStepLimitReadSpec | 1/7 |
| no-step-unpooled-cleanup | SqlStepLimitReadSpec | 2/7 |
| no-step-return | SqlStepLimitReadSpec | 1/7 |
| no-step-borrow | SqlStepLimitReadSpec | 2/7 |
| no-step-test-query | SqlStepLimitTestAndCancelSpec | 3/8 |
| no-step-test-cleanup | SqlStepLimitTestAndCancelSpec | 1/8 |
| no-step-driver-close | SqlOpenConnectionSpec | 1/13 |
| timer-ignores-finished | SqlOpenConnectionSpec | 5/13 |
| caller-let-go-at-limit | SqlOpenConnectionSpec | 2/13 |
| kill-without-raw-close | SqlStepLimitTlsSpec | 2/2 |
| sockets-not-kept | SqlStepLimitTlsSpec, SqlOpenConnectionSpec | 3/15 |
| expire-closes-open | SqlOpenConnectionSpec | 1/13 |
| new-holder-after-expiry | SqlOpenConnectionSpec | 1/13 |
| borrow-expiry-thrown | SqlStepLimitReadSpec | 2/7 |
| borrow-time-not-counted | SqlStepLimitReadSpec | 1/7 |
| probe-own-full-limit | SqlStepLimitTestAndCancelSpec | 3/8 |
| probe-query-timeout-back | SqlOpenConnectionSpec | 1/13 |
| cancel-without-limit | SqlStepLimitTestAndCancelSpec | 3/8 |
| limit-per-address | SqlStepLimitTestAndCancelSpec | 1/8 |
| cancel-login-old-limit | SqlStepLimitTestAndCancelSpec | 1/8 |
| poison-case-removed | SqlOpenConnectionSpec | 1/13 |
| step-around-query | SqlStepLimitGuardSpec | 3/5 |
| borrow-reset-not-capped-by-deadline | SqlStepLimitReadSpec | 1/8 (4.5 s against a 3 s bound) |

## After evaluation 1

`evaluation-1.md`, suggestions 1 to 4. The case for suggestion 1 (a slow lookup, then a silent idle connection) is new, so
the new specs now hold 36 cases. `green-run2.txt`: the five new specs with the `SqlConnectionPool*`,
`SqlDriverErrorOpenConnectionSpec` and `SqlConnectDeadline*` specs, 179 cases in 14 suites, 0 failed. The full suite was
not run again.
