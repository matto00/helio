## Evaluation Report — Cycle 2 (evaluation-2.md)

Reviewed HEAD `f98db045a057ed1352303a243458b9a063254f08` against base `8d6033168141bfa17d09b4e6875b48ca10e7442e` (resolved live). The cycle-2 delta is `dd543aa96..f98db045a`.

### Phase 1: Spec Review — PASS
Issues: none.

- Cycle-1 CR1 is resolved. All three dead imports are gone:
  - `DataSourceProtocol.scala`: `CostReasonResponse` dropped from the import, `EvaluatedPipeline` import removed.
  - `model.scala`: `curatedDecodeError` import removed.
  - `DataSourceProtocol`'s own remaining `curatedDecodeError` import still has uses (3 occurrences).
- Throttle wait vs `maxWaitSeconds` (cycle-1 suggestion): `RestRetry.afterRetryable` now fails fast when the throttle remainder exceeds the retry allowance, and it counts `max(delay, throttle)` into `waited`. The spec's bound ("a request SHALL wait no more than `maxWaitSeconds` across its retries") therefore now holds when the throttle is set.
- The throttle-vs-paging-deadline check is unchanged in `attempt`, so C3 still holds.
- New test: `{maxWaitSeconds: 1, minIntervalMs: 60000}` gives `HTTP 429: the 60 s throttle wait before retrying is more than the 1 s retry wait allows`, with one request and no sleep.
- The red for the new tests is in `evidence/red-cycle2.txt`. It is consistent with the cycle-1 code: the old code slept the throttle and printed the saturated number.
- Standing constraints C1–C4 still hold.
- `design.md` D4 now matches the code: backoff is clamped on the full step `c`, and an oversize throttle remainder fails now.

### Phase 2: Code Review — PASS

**Gates** (run fresh by me in `WORKTREE_PATH`, lane DB, `ANTHROPIC_API_KEY` empty):

- **`sbt testFull`, 6 shards:** 1012 + 1522 + 1915 + 2978 + 1661 + 1959 = 11,047 succeeded, 0 failed. That is 2 more than cycle 1, matching the two new tests.
  - Shards 2 and 5 first hit my own 290 s wrapper timeout while running back-to-back.
  - Each was re-run alone (about 270 s each) and exited 0.
  - No processes from this worktree lingered.
- **Targeted connectors, protocols, proposal and `services.sources` specs:** 947 succeeded, 0 failed. The three new or changed tests ran by name.
- **Root jest (helio-mcp):** 95 suites and 1047 tests passed.
- **Other checks**, all exit 0:
  - `npm run lint`
  - `format:check`
  - `check:schemas`
  - `check:scala-quality`
  - `check:openspec`
  - `check:spec-structure`
  - `check:helio-mcp-types`
  - `check:no-credential-leak`

**Moves:**

- `SourceService.toEphemeral` became `RestEphemeral.from`, and the body is verbatim.
- The validation chain is now `validateTuning`, which is `validatePagination` then `validateRateLimit`, in the same order as before, followed by `rejectBodyOnSafeMethod`.
- Both call sites (infer and test, `(None, Some(_))` branch) are updated. Behaviour is preserved.
- The bare-url create uses `validateTuning` with identical semantics. The packed `pagination = ..., rateLimit = ...` line is split.

**Line counts:** no touched source file exceeds its main line count.

| File | Main | Now |
| --- | --- | --- |
| SourceService.scala | 547 | 529 |
| DataSourceProtocol.scala | 843 | 833 |
| model.scala | 1058 | 1003 |

- No other non-openspec file changed on the branch grew past ~400.
- The new test file `RestRateLimitRetrySpec.scala` is 300 lines. That is above the ~250 soft budget but well under the ~400 rule.

**Other cycle-2 changes:**

- **Saturated `Retry-After`:** delta-seconds values are now named as sent (`sent`), with HTTP-dates still formatted from the parsed value. The test pins `the API asked to wait 99999999999999999999999999 s`.
- **`Thread.sleep` scan:** now asserts that at least one file was scanned, so it is no longer vacuous.
- **Doc comment:** `pipelinesHandlers.ts:58` now lists `rateLimit`.
- **Mutation evidence:** headers name the mutated production file, and M8 has a literal diff.
- **Messages and logs:** still carry no body and no URL.
- **Error handling:** unchanged.

### Phase 3: UI Review — PASS
- The cycle-2 delta touches no Phase-3 trigger path: no `frontend/**`, `ApiRoutes.scala`, `schemas/**` or `openspec/specs/**` file.
- The cycle-1 Phase-3 evidence still stands for the branch's `schemas/**` change:
  - `/sources` loaded with 0 console errors.
  - The live `400` seam for invalid `rateLimit` was checked on `POST /api/sources` and `POST /api/sources/infer`.
- No servers were started this cycle.

### Overall: PASS

### Non-blocking Suggestions
- `RestRetry.scala`: `sent` keeps the header's digits verbatim, so `Retry-After: 0050` would read "0050 s". This is cosmetic.
- `RestRateLimitRetrySpec.scala` (300 lines) could split its paged-read and throttle cases into a sibling spec if it grows further.
