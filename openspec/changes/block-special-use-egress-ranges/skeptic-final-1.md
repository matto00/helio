## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed commit `e0640a33eab681b7be794de51bb4e94bf30e2574` against the live base `211392b7a62fc4133f720ce336dc6794c5e80fdd`.

### What I verified (with evidence)

**AC1, the ranges are blocked, with tests: met.**

- `ContentSourceSupport.scala` holds `0.0.0.0/8`, `100.64.0.0/10`, `64:ff9b::/96` and `2002::/16` as table rows, plus the
  seven neighbours of design D2. The matcher compares every prefix bit and only networks of the same byte length. It is
  OR-ed into `isBlockedAddress`; no earlier check was removed.
- `git grep isBlockedAddress` over `backend/src/main`: REST, URL, CSV, SQL (socket factories included), BigQuery, Cloud
  Storage, S3 and the pipeline engine all default to this one predicate. No second list of refused classes exists for
  outbound destinations.
- Own run of `ContentSourceSupport*Spec`, `RestConnectorEgressGuardSpec` and `SqlHostSeamBlockedClassesSpec`: 4 suites,
  175 succeeded, 0 failed, 0 canceled.
- The tests can fail. `red-run.txt` was committed with the tests in 3f0736849, before the fix: 80 of 141 red, all 11
  range tests among them, and its connect attempts fail with "Network is unreachable". The mutation files show 11, 9 and
  2 red tests, as design D5 predicts. The `240.0.0.0/4` survivor is an equivalent mutant: `/3` adds only multicast.
- `ContentSourceSupport.scala` at HEAD has the hash recorded for the fixed file, so no mutation was left behind.

**AC2, REST reads pass a byte limit: already true on main, read in the code.**

- 2xx page reads: `RestRequestIssuer.scala:197`, `toStrict(timeout, limit)`.
- Connection test: `RestResponseReads.countWithinLimit`, for a declared and for a streamed length.
- Non-2xx bodies: `readBodyPrefix` with `RemoteErrorText.MaxBodyBytes`. Retryable replies are cancelled unread.
- Every caller passes `limitOf(config)`, the bare-URL limit, or the server default.
- Own run of the REST driver, error-cap, read-path, read-limit and `GuardedObjectFetch` specs: 11 suites, 106 succeeded, 0
  failed. The "2xx size ceiling" tests cover the exact limit and one byte over it.

**Scope and gates.**

- One production file changed. No route, schema, migration or frontend edit, so no UI review.
- The spec delta keeps the whole existing requirement and its scenarios and only adds to them (diffed against the main spec).
- `check:scala-quality`, `check:openspec` and `check:no-credential-leak` exit 0.
- I did not repeat the full backend suite. The executor's ten shard logs each report 0 failed and 0 aborted.
- I did not open the guard, so I did not reproduce the red and mutation runs. I read their raw output.

### Verdict: CONFIRM

### Non-blocking notes

- The PR text should state the two costs the design accepts: a network that uses DNS64 has its IPv4-only hosts refused,
  and a source on a carrier-grade NAT address (such as an overlay-network host) stops working.
- MINOR, outside this ticket: `GoogleTokenClient.scala:79` and `OAuthRoutes.scala:78,102` read replies with `Unmarshal`
  and no explicit limit. Neither is a REST connector read; the evaluator raised the first as well.
