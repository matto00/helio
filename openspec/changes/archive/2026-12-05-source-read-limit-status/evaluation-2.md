## Evaluation Report — Cycle 2 (evaluation-2.md)

Reviewed HEAD `f3fd4e5654b40c10893812f33adcd059b331165c`. That is cycle-1 HEAD `232d13e38` plus `f3fd4e565`. I read the
incremental diff `232d13e38..HEAD` in full.

### Phase 1: Spec Review — PASS

- CR5 is fixed. `specs/fetch-error-envelope/spec.md` MODIFIES "REST remote error body is read with a byte bound":
  - The requirement header matches the base exactly.
  - The base body and the three unchanged scenarios are carried over verbatim.
  - "Success path unchanged" is narrowed to bodies at or under the limit.
  - Two scenarios are added: an over-limit 2xx body gets the curated message on fetch and on the connection test, and
    a truncated 2xx body keeps `Request failed`. Both match the code and the ErrorCapSpec tests.
  - `openspec validate source-read-limit-status --strict` reports the change as valid.
- Task 4.3 is now marked done and attributed to the evaluator's cycle-1 live check, which is accurate.
- C1 is still honoured. This cycle changed no mapping code.

### Phase 2: Code Review — PASS

Each cycle-1 change request is actually fixed, not just re-worded:
1. CR1, `SourceRefreshPreviewOps.scala:97`: the trailing comment now appears once.
2. CR2, `RestResponseReads.scala`: `isBodyTooLarge` and its scaladoc now come first. The HEL-1877 scaladoc sits
   directly on `countWithinLimit`, and its text is corrected: an over-limit body fails with
   `ResponseBodyTooLargeException`, which maps to the curated message, and a slow body keeps `Request failed`. Both
   statements are true of `RestRequestIssuer`'s recover arms. "passed its size limit" became "went past", which is
   clearer.
3. CR3, `RestApiConnectorDriverErrorCapSpec.scala`: `import java.net.{InetAddress, ServerSocket}` was added. Line 147
   is now `new ServerSocket(0, 5, InetAddress.getLoopbackAddress)` with no inline FQN.
4. CR4: `SourceReadLimitRunRouteSpec` (new, 61 lines) drives the real `PipelineRunSubmitRoutes(service,
   dummyUser).routes` over a real run service, driver and local stub. It asserts what goes on the wire:
   - status `503`, `Retry-After: 10`, and the full body `message` `Source "paged-rows10": <busy message>` while the
     permit is held;
   - status `422`, no `Retry-After`, and the full curated body-limit message.
5. Non-blocking item from cycle 1: the `RestPagedFetch.scala` import is now grouped with the other `com.helio`
   imports.

Red-first judgment for `SourceReadLimitRunRouteSpec`, as the orchestrator asked:
- It is a valid mutation-proven test. It does not need to be relabelled as a guard.
- The 503 case pins behaviour this change introduced. At the red commit `106d651b6`, `ServiceUnavailable` mapped to
  500; at base, a busy refusal was 422. So the property was red before the implementation; only the test was written
  late, to close CR4.
- Its failability is shown by two named mutations, both confirmed in their logs:
  - M16 removes the `completeError` 503 arm: 2 FAILED in `mut-M16.log`, the route spec and ServiceResponseUnavailableSpec.
  - M17 maps it to 502: 1 FAILED in `mut-M17.log`.
- The 422 case has no named mutation of its own (see the non-blocking suggestions). Its message assertion is the
  same text `SourceReadLimitRunStatusSpec` pins, and that spec has recorded red (red-run.txt, M15).

Gates, re-run fresh for what this cycle touched:
- Production changes this cycle are comment, scaladoc and import order only (3 files). The rest is test and spec
  files.
- `sbt testOnly` (`-J-Xmx3g`, `nice -n 19`) on SourceReadLimitRunRouteSpec, RestApiConnectorDriverErrorCapSpec,
  RestApiConnectorDriverPaginationSpec, SourceReadLimitSourceStatusSpec, SourceReadLimitRunStatusSpec and
  ServiceResponseUnavailableSpec: **64 succeeded, 0 failed**, exit 0. Log:
  `/home/matt/Development/helio/.concertino/scratch/HEL-1964/eval2-affected.log`.
- I did not re-run the full 10-shard sweep. Cycle 1 ran it on `232d13e38` (about 11,920 passed, 0 failed), and this
  cycle changed no executable production code.
- `npm run check:scala-quality`: clean. No touched file is over 400 lines (largest: `PipelineProposalAnalyze.scala`,
  357).
- The working tree is clean, and no mutation is left in the diff.

### Phase 3: UI Review — PASS (carried)

No UI-affecting files changed this cycle, and no production logic changed. The cycle-1 live check stands: 422 with the
curated message on sample, source preview, refresh, infer, step preview, dry run and real run, and the curated message
shown in the step-preview UI. Evidence:
`/home/matt/Development/helio/.concertino/runs/HEL-1964/evidence/.concertino/scratch/HEL-1964/eval-live/step-preview-422.png`.
I started no servers this cycle.

### Overall: PASS

### Non-blocking Suggestions
- `mutations.txt`: name a mutation for the route spec's 422 case too. For example, re-run M15 (body message reverted
  to `Request failed`) against `SourceReadLimitRunRouteSpec`, so every new assertion has its own recorded red.
- `origin/main` has moved past the review base (HEL-1943 merged as `c706c2527`). Per the driver brief, merge from main
  before the final gate. The branch does not touch HEL-1943's files, but the merged tree still needs its own gate run.
