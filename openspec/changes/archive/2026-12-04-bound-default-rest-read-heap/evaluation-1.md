## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `6caf8dfeb9997b395630c8f33844aa7cd9f2a125`, diff base `4e53a8b37851ab4ad9e0ea0c6b2f990e5cce2ba6` (from `resolve-review-base.sh`, live).
Scratch output: `/home/matt/Development/helio/.concertino/scratch/HEL-1961/eval1/`.

### Fresh gate runs (evaluator's own)

| Gate | Result |
| --- | --- |
| `sbt testFull`, all 10 shards (`HELIO_TEST_SHARD_COUNT=10`, index 0-9, lane DB `helio_hel1961`, `nice -n 19 sbt -J-Xmx3g`) | **green**: 11,758 succeeded, 0 failed, 5 canceled. The 5 cancels are measurement specs that only run with `HELIO_MEASURE=1` (RunPathHeapSpec, DatasetWriteSubmitLatencySpec x3, OutputFilteredMetricMeasurementSpec), so they are not caused by this change. This covers the gap the executor reported for task 4.3 (api.routes, infrastructure.*, spark.*, eval.* and services.* all ran). The shard partition check passed too, so every new spec has a weights row. |
| `testOnly` DefaultReadPoolsSpec + DefaultReadDriverSpec + DefaultReadRunLimitsSpec + RowCapReadPathsSpec, run 3 times | green 3/3 (43 tests each time, no flakes) |
| RowCapRunSpec | file not changed in the diff; "should be held from before the first page request until the rows exist, one permit per read (R6/M11 order)" passes (shard 9) |
| `npm run lint`, `npm run format:check` (root) | green |
| `check:cloud-run-cpu`, `check:cloud-run-cpu:selftest` | green (the selftest has workflow-missing, script-removed, non-2Gi, two-token and mismatch cases) |
| `check:scala-quality`, `check:openspec`, `check:spec-structure`, `check:schemas`, `check:repo-integrity`, `check:no-credential-leak`, `check:test-temp-dir-hygiene`, `check:ci-complete-needs` | green |
| `openspec validate bound-default-rest-read-heap --type change` | valid |

### Phase 1: Spec Review — FAIL

- AC1 (refused before parse, or within the per-read budget): met. `RestRequestIssuer.decode` scans, estimates and refuses over 384 MB before `utf8String`/`parseJson`. My run of DefaultReadHeapSpec reproduces the recorded readings within 0.1 MB. The densest shape, S5b, reads 326.8 MB with E at 362.0 MB.
- AC2 (stated concurrent bound): met. It is 256 + 384 = 640 MB, stated in `measurements.md`, CLAUDE.md and the spec.
- AC3 (before and after on the same shapes): met (`.concertino/runs/HEL-1961/evidence/before-default-read-heap.txt`, `after-default-read-heap.txt`).
- AC4 (no false refusals, shapes stated): met, with the R1-R5 and X1/X2 shapes.
- Owner ruling 1 (2 GiB in both deploy paths, its own pool, opt-in untouched): met. `cd-backend.yml` `flags:` and `infra/deploy-backend.sh` both set `--memory=2Gi`, and the guard checks them.
- Owner ruling 2 (4 per principal, both failure modes documented): the CLAUDE.md "Per-source read limits" bullet and the spec delta both state the two failure modes plainly. The PR body does not exist yet, so I could not check it.
- Scope addition (RowCapReadPathsSpec race): met. RELEASED is now logged inside a `transform`, and `holding` awaits the gated future. Test titles are unchanged. The red file shows the exact missing-RELEASED failure, and the green-under-delay file is committed. The 5.3 grep is recorded.
- **Task 2.1 is marked `[x]` but is not complete** (the executor says so itself). These items from the design D6 / task 2.1 test list are missing:
  - the HEL-1901 probe outliving the fetch: capacity is held while the probe runs and is full once it ends;
  - a body-pool wait crossing the paging deadline, which should end through `overdue` with no request issued;
  - the deadline firing while page k+1 waits on the **parse** pool;
  - the Owned-context and ephemeral-caller principal cases: only `Internal` is exercised, and nothing checks that `inferSchemaEphemeral(…, Some(user))` keys the slot on the caller;
  - the effective-limit body weighting for a `maxResponseBytes` below 8 MiB (see Phase 2, CR3).
- **Task 6.1 is marked `[x]` but the slot-leak matrix is incomplete.** The non-2xx, too-dense, body-pool-busy and deadline-mid-body cases exist. Exactly-once release is not tested on a request failure (connection refused), on a parse-pool busy timeout, or on a thrown exception. A slot waiter that is really queued (the real `PrincipalSlots` queue, not an override that never grants) at the moment the paging deadline closes the holder is also not tested.
- **Red-first (C1, binding; tasks 2.1/6.1/6.2 "red output committed").** The only red evidence for the main implementation is `evidence/red-mutation-no-reservation.txt`, a mutation run of DefaultReadDriverSpec alone, committed after the code. That run shows 10 of its 13 tests failing. DefaultReadPoolsSpec and DefaultReadRunLimitsSpec have no red evidence at all, even though task 6.2 says "red output committed". `evidence/red-cloud-run-selftest.txt` is a module-link `SyntaxError` (missing export `checkMemoryParity`), not a failing assertion. It does not show the selftest cases failing for the right reason. The ordering cannot be repaired now, but the evidence that each spec can fail can still be supplied (CR2).
- Task 4.3 is unchecked. My full `testFull` run above is green, so only the bookkeeping remains.
- The scenario "A fifth concurrent read of one owner waits, then fails, while another owner proceeds" is not tested as the spec states it (Phase 2, CR4).
- Constraints C1/C2: C2 is honoured (opt-in path unchanged, RowCapRunSpec permit-order title unchanged and passing). C1 is not met on red-first, as above. The other C1 items (scratch location, lane DB, no prod) show no violation in the diff.

### Phase 2: Code Review — FAIL

The production code is sound, and I found no correctness defect.
- The body reservation is taken in `RestRequestIssuer.reserved` before `send` issues `singleRequest`. DefaultReadDriverSpec "reserve the body at the limit BEFORE the request reaches the server" proves this: the stub server sees 8 MiB in use when the request arrives.
- On 2xx headers the reservation shrinks to `Content-Length`.
- Every outcome of `send` ends in `transform { hold.releaseAll() }`, including a synchronous throw, which is wrapped by `try … catch NonFatal`.
- The parse reservation passes to the read through `PageHold.parsed()` and is released at the next `begin` or at `finish`.
- `finish` never releases a reservation that in-flight work still holds. The deadline-mid-body test proves this.
- Lock order matches design D4b: slot, then body, then parse, with body and slot released on the parse grant.
- `isLimitError`/`forSource` strip an optional `^Page \d+: ` prefix and match parameterised messages by prefix. The per-owner message interpolates `PerPrincipalSlots`.
- The connector-resolver extraction moves the code without changing it.
- Touched production files are all under 400 lines: `RestApiConnectorDriver.scala` went from 395 to 368 lines and `RestRequestIssuer.scala` from 141 to 205. `SourceService.scala` (505) was already over before this change and only one line changed, so this PR does not grow it.
- Weights rows were added for all four new suites.
- `check:scala-quality` is clean.

Issues:
1. Tests are missing for paths the design marks as must-test (see Phase 1). These are exactly the paths where a reservation leak would lock an owner out of default REST reads until the process restarts (design D4b). The code handles them, so the risk is regression cover, not a present bug.
2. `DefaultReadDriverSpec.scala:130-141`: the test "key the slots on the connector owner, **and weight the body by the effective limit**" builds `cfg("owner-b", "/slow").copy(maxResponseBytes = None)` and asserts `p.body.inUse shouldBe Eight`. It never sets a `maxResponseBytes` below 8 MiB, so the effective-limit half of the title is untested. A mutation that always reserves a flat 8 MiB (`math.min(bodyLimit, …)` changed to a flat `8 MiB`) would still pass.
3. `DefaultReadDriverSpec.scala:186-199`: the per-owner cap test uses `new PrincipalSlots(2)` rather than the production default of 4. It also starts owner-d's read only after the waiting read (a3) has already failed, so it does not show the other owner proceeding *while* the 5th waits. The spec scenario says "one owner has 4 … starts a fifth, while a different owner starts a read; THEN the other owner's read proceeds immediately, and the fifth read waits and then fails".
4. `backend/src/test/scala/com/helio/api/routes/pipelines/DraftPreviewHeapSpec.scala:52-53` still says the production heap is "about 768 MB: `-XX:MaxRAMPercentage=75.0` in the `Dockerfile` over `--memory=1Gi` in `infra/deploy-backend.sh`". That is now false: the script says `--memory=2Gi`. Task 4.2's grep rule allows only historical or explained mentions. `DraftPreviewConfig.scala` and `RunLimits.scala` were updated correctly; this sibling comment was missed.

### Phase 3: UI Review — N/A

This change touches only the backend, deploy files, docs and openspec. No file matches `frontend/**`, `ApiRoutes.scala`, `schemas/**` or `openspec/specs/**`; the spec delta is under `openspec/changes/`. I started no dev servers.

### Overall: FAIL

### Change Requests

1. **Write the missing D6 / task 2.1 / 6.1 tests**, in `DefaultReadDriverSpec` or a new sibling spec if that file would pass about 400 lines (add a weights row for any new file). Each case must assert that capacity is held while the in-flight work runs, and that `body.inUse == 0`, `parse.inUse == 0` and `slots.held(owner) == 0` once it ends:
   - (a) the HEL-1901 page-one probe outliving the fetch. Use a short paged page-1 response from a page/offset source with the probe path blocked, and a 1 s deadline.
   - (b) a body-pool wait crossing the paging deadline. Fill the body pool, use a 1 s deadline, and assert the error starts with `Pagination exceeded its 1 s total time budget` and that the stub's hit count does not grow.
   - (c) the deadline firing while page 2 waits on the parse pool. Pre-fill the parse pool and assert the waiter is cancelled and the pool is full afterwards.
   - (d) exactly-once release of slot and body on a request failure: point the config at a closed port, and the result should be `Request failed`.
   - (e) exactly-once release on a parse-pool busy timeout: parse pool full, short `acquireTimeout`, and the result should be `LargeReadGate.BusyMessage`.
   - (f) exactly-once release on a thrown exception: for example a `PrincipalSlots`/pool override whose `acquire` or `release` path throws once.
   - (g) a real queued slot waiter (the production `PrincipalSlots` queue) pending when the paging deadline closes the holder. Afterwards all 4 slots should be free and `principalsTracked == 0`.
   - (h) principal keying through `ConnectorResolveContext.Owned(user)` (the connector's `ownerId`, not the caller) and through `inferSchemaEphemeral(cfg, Some(userId))` (the caller).
2. **Supply red evidence that each new spec can fail** (C1 / task 6.2). Commit a `.txt` per spec under `openspec/changes/bound-default-rest-read-heap/evidence/`:
   - a mutation run of `DefaultReadPoolsSpec`, for example `WeightedReadPool.release` not re-checking waiters, or `PrincipalSlots.release` not removing the entry at zero;
   - a mutation run of `DefaultReadRunLimitsSpec`, for example `isLimitError` without the `Page n:` strip. This should turn (a), (b) and (d) red with "Pipeline execution failed".
   - the new tests from CR1 shown red under a mutation that removes the release they guard;
   - `check-cloud-run-cpu.selftest.mjs` run against the pre-change checker's *rule* (memory rule stubbed out, export present), so each memory case fails on its assertion rather than an import `SyntaxError`.

   Then mark tasks 2.1, 6.1, 6.2 and 4.3 truthfully. My testFull run in this report can be cited for 4.3.
3. `DefaultReadDriverSpec.scala:130-141`: add a source with `maxResponseBytes = Some(1 MiB)` (a default-limit read below 8 MiB) and assert `p.body.inUse shouldBe 1 MiB` while it is blocked. Alternatively, drop "and weight the body by the effective limit" from the title and cover it in a separate test; a title must not claim an untested property.
4. `DefaultReadDriverSpec.scala:186-199`: run the cap test with the production `new PrincipalSlots()` (4 slots, from `SourceReadLimits.PerPrincipalSlots`). Hold 4 blocked `/slow` reads for owner-c, start the 5th and owner-d's read at the same time, and assert that owner-d's read completes `Right` *before* the 5th fails with `PerPrincipalBusyMessage`. Keep the `body.inUse == 4 x 8 MiB` assertion during the wait.
5. `DraftPreviewHeapSpec.scala:52-53`: correct the comment to say the 192 MB budget was sized against the former 768 MB heap (`--memory=1Gi`) and that prod is 2 GiB / 1,536 MB since HEL-1961, matching the `DraftPreviewConfig.scala` wording.

### Non-blocking Suggestions

- `DefaultReadHeapSpec` runs in CI (16 s weight) with two kinds of risky assertion:
  - `E >= 1.10 x reading`, where the measured margin is about 0.7% at S5b (362.0 / 326.8 = 1.108) and S5e (256.2 / 231.4 = 1.107);
  - a wall-clock `scan <= 50 ms`, which measured 4-15 ms here.

  Both readings were stable across my run and the executor's, but CI runs on a different machine and heap size. Consider the `HELIO_MEASURE=1` gating the other measurement specs use, and keep only deterministic count/estimate assertions unconditional (E <= 384 MB per shape, an empty pool admits E). That way a measurement on a slow runner cannot block a merge.
- `RowCapRunSpec` "should leave a default-limit dense body unscanned and unaffected (R8 default)" (file unchanged) and the kept spec scenario "Default-limit reads are not scanned" now describe something false: default bodies are scanned. The spec explains why its title is kept. A follow-up can rename the test (not the permit-order one, which C2 pins).
- `measurements.md` §1.4: the source preview route (`SourceService.previewRest`) returns a limit message as `BadGateway(<msg>)` without the source name. The new requirement says every limit error "SHALL reach the user of a run, preview or sample naming the source". The route is scoped to one source, so this is acceptable, but either name the source there (`SourceReadLimits.forSource(source.name, err)`) or narrow the spec sentence to run, step preview and sample.
- `DefaultReadHeapSpec.scala:83` writes `new java.lang.StringBuilder` inline. It copies the `LargeReadHeapSpec` precedent and `check:scala-quality` does not flag `java.lang`, but CONTRIBUTING's Imports & Qualifiers rule prefers an import, such as `import java.lang.{StringBuilder => JStringBuilder}`.
- The PR body must carry the per-owner cap section quoting owner ruling 2, the RowCapReadPathsSpec section, and the 6.5(e) note. I could not check these before the PR exists.
