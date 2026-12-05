## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD 83556e0d221631c5d38aca62fea2e7f8e2dfd6b8 (plus the uncommitted measurements.md preview-row fix). The diff base was resolved live
with `resolve-review-base.sh`: 4e53a8b37851ab4ad9e0ea0c6b2f990e5cce2ba6.

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` returned READY on branch `bug/bound-default-rest-read-heap/HEL-1961`.
- **Gates, re-run myself.** I ran `nice -n 19 sbt -J-Xmx3g "testOnly DefaultRead* DefaultReadRunLimitsSpec RowCapReadPathsSpec RowCapCreateAndSampleSpec LargeReadGateSpec JsonValueScanSpec RestPaged* RestRetr*"` against the lane DB with `HELIO_MEASURE=1`. Result: 11 suites and 96 tests, all passed, EXIT=0 (log at `.concertino/scratch/HEL-1961/skeptic-sbt-1.log` in the main checkout). Other checks:
  - `npm run check:cloud-run-cpu`: OK.
  - `check:cloud-run-cpu:selftest`: all PASS, including every memory case.
  - `openspec validate bound-default-rest-read-heap --type change`: valid.
  - For the full suite (11,770 tests in testFull) I rely on the evaluator's pasted shard table and did not re-run it.
- **AC3 (measured before and after, same shapes, flags stated).** My `HELIO_MEASURE=1` run of `DefaultReadHeapSpec` reproduces `after-default-read-heap.txt` within 0.1 MB on all 16 shapes. Examples:
  - S5b: 327.0 MB measured, estimate 362.0 MB.
  - S5a: 216.9 MB measured, estimate 280.0 MB.
  - S3 per-page increment: 43.2 MB.

  The flags are stated in measurements.md: `-J-Xmx3g` and a forked `-Xmx3g` JVM. The before numbers match the ticket's main baseline within 0.3 MB.
  - The HEL-1012 opt-in-only shapes (S4 and S7 above 8 MiB) are correctly out of scope.
- **AC1 (per-read bound).** Every 2xx body of a default-limit read is scanned, then estimated (`RestRequestIssuer.scala:172-185`). A body estimated over 384 MB is refused before decode with the curated too-dense message. The largest estimate over any body of 8 MiB or less is 362 MB, which is under 384, so nothing that works today is refused.
  - Caveat: see CR1. The key term of that estimate is not covered by any test.
- **AC2 (per-instance bound).** Body pool 256 MB plus parse pool 384 MB, stated as 640 MB of 1,536 MB, and 954 MB including the opt-in and draft-preview bounds. The residual that is not bounded (rows a read keeps) is named honestly.
  - `WeightedReadPool` grants in arrival order, re-checks on release, has no head-of-line blocking, and hands back weight when a waiter loses a race (`DefaultReadPools.scala:24-73`).
- **AC4 (no false refusals).** The R1-R5 realistic shapes, the extremes X1/X2 and the paged S3 are all admitted.
- **Body reserved before the request.** `DefaultReadDriverSpec:17-21` checks it server-side: `seen` records `body.inUse` when the request arrives, and it equals 8 MiB. The reservation is shrunk to `Content-Length` (`RestRequestIssuer.scala:124`). A chunked response keeps the full reservation (test at :61).
- **Per-owner cap of 4.** `DefaultReadDriverSpec:104-122` uses the production `PrincipalSlots()` default of 4. It shows:
  - the 5th read waits and takes no body capacity;
  - owner-d's read finishes in under 1 s;
  - the 5th then fails with `PerPrincipalBusyMessage`.

  The principal is the connector owner: `RestApiConnectorDriver` sets `reads.principal` in `buildResolvedRequest`, `fetchPaged` and `inferSchemaForConnector`. For a bare-URL read it is the caller; both production callers pass `Some(user.id)`.
- **Limit messages through the page prefix.** `SourceReadLimits.isLimitError` strips `^Page \d+: ` and matches parameterised messages by prefix. `DefaultReadRunLimitsSpec` (a)-(d) assert the exact `Source "x": Page 2: ...` errorLog. The preview path now names the source, which matches the measurements.md fix.
- **Leak-freedom.** I read every outcome path:
  - `reserved(...).transform { hold.releaseAll() }`, plus an exception guard around `send`;
  - the `begin` `Failure` branch releases the slot;
  - the holder's `step` releases a grant that races `finish`.

  There are 13 mutation runs in `evidence/red-*.txt`. Each names its mutation and shows the targeted test failing on its assertion. `NOT-red-wait-ignores-paging-deadline.txt` is honestly disclosed, and the behaviour it covers is in practice enforced by `finish()` cancelling the pending waiter.
- **Red-first (C12) not met.** I judge the mutation evidence adequate for the pools, slots, holder, principal keying, body weighting and page-prefix recognition. It does not cover the estimator's key count (CR1).
- **Scope addition (RowCapReadPathsSpec race).**
  - The fix is test-only, using a `transform` on the read future.
  - The title is byte-identical.
  - The red run under a forced delay shows `Vector(ACQUIRED, /body9mib, EXTRACT)` with RELEASED missing; the green run under the same delay is 8/8.
  - The `holding` helper race is also fixed and reported.
- **`--memory=2Gi` and its guard.** Both `cd-backend.yml` `flags:` and `infra/deploy-backend.sh` carry `--memory=2Gi`. The checker requires exactly one `--memory=2Gi` per path, plus parity between the paths. It is wired into `ci.yml:63-64` and `.husky/pre-commit`. The MCP deploy rule is unchanged.
- **Docs.**
  - CLAUDE.md "Per-source read limits" states the scan and estimate, the 384/256 pools, the 4-per-owner cap, both accepted failure modes, and the per-instance 640/954 MB bound.
  - The `DRAFT_PREVIEW_MAX_IN_FLIGHT` row now says "former 768 MB" heap and that the budget is unchanged.
  - The `RunLimits` and `DraftPreviewConfig` comments are updated.
  - docs/deployment.md has a new section.
  - I could not check the PR body (owner ruling 2 section, the paging time-out now reaching errorLog): no PR exists yet.
- **No UI change** (no `frontend/` files in the diff), so I did not run a visual judgment.

### Verdict: REFUTE

### Change Requests

1. **The production key count of the estimate has no test, and the "after" measurement does not use the production scanner. Task 3.1 is marked done but its Verify step was not done.**
   - `JsonValueScan.scan` is called only at `RestRequestIssuer.scala:173`, and `counts.keys` is asserted nowhere. `JsonValueScanSpec` is not in the diff, yet task 3.1's Verify reads "JsonValueScanSpec extended and green".
   - `DefaultReadHeapSpec` computes values and keys with its own counter (`valuesAndKeys`, lines 42-66) and times only `JsonValueScan.count`. So `after-default-read-heap.txt` is not "through the production scan + pool path" (design D5 / task 4.1).
   - The driver-level `/dense` test is refused with or without keys (about 611k bytes vs a 100k budget even at keys=0). `DefaultReadPoolsSpec:237-241` passes keys=0.
   - Consequence, by inspection: mutating `keys += 1` to nothing (`JsonValueScan.scala:45`) would pass the whole suite. Yet it silently under-estimates every object-dense body by 82 B per key. For S5d that is about 261 MB down to about 160 MB, below its 228.5 MB measured reading. That voids AC1's upper-bound guarantee for those shapes.
   - Required:
     - (a) add `JsonValueScanSpec` cases asserting `scan(...).keys`: flat object, nested objects, a key with escaped quotes, whitespace before `:`, string values (not keys), and an empty object;
     - (b) in `DefaultReadHeapSpec`, assert deterministically (outside the `HELIO_MEASURE` gate) that `JsonValueScan.scan(page, Long.MaxValue / 4)` equals the harness's `(values, keys)` for every shape, so the recorded E is the production E;
     - (c) commit a mutation run (`keys` never incremented) showing (a) or (b) red;
     - (d) make task 3.1 and 4.1 text truthful.
2. **On a paged read, `finish()` can release a page's parse reservation while that page's rows are still being extracted. This breaks the spec delta's SHALL and contradicts the holder's own doc comment.**
   - The issuer's `decode` calls `PageHold.parsed()` right after the parse (`RestRequestIssuer.scala:182`), which moves the reservation into the holder's `heldParse`. The page's extraction then runs later, synchronously, in `RestPagedFetch.loop` (`toRows(page.json)`, `acc ++ rows`, `RestPagedFetch.scala:81-86`), and in the HEL-1901 probe at lines 124-125.
   - The 120 s deadline timer completes `result` independently (`RestPagedFetch.scala:53-55`). That runs `withReads`'s `transform { reads.finish() }` (`RestApiConnectorDriver.scala:85-86`), and `finish()` calls `releaseHeldParse` (`ReadReservations.scala:226-230`). So a page's estimate (up to 362 MB) goes back to the pool while its AST and rows are still live.
   - This is contrary to the following:
     - the spec delta: "When a read is abandoned while such work [buffering, parsing, extracting rows] is still running, the reservation SHALL stay held until that work ends";
     - design D4b: close never releases "rows still being extracted";
     - the class doc at `ReadReservations.scala:9`: "releases the parse reservation of a page whose extraction is over".
   - No spec covers it. The D6 list has body-mid-read, parse-pool waiter and probe cases, but no blocked-extraction case.
   - The window is short (the synchronous extraction when the deadline fires), but the design gate made this exact invariant binding over rounds 2 and 5.
   - Required: hold the read's extracted-page reservation until the paging loop's (and probe's) own continuation has ended, not the deadline-completed result. One option is for `RestPagedFetch` to expose the loop future and the driver to release the held parse on it. Add a test with a blocking `toRows` stub, asserting `parse.inUse > 0` after the deadline completes the fetch and 0 once extraction returns.
   - If the orchestrator instead rules the window acceptable, the spec sentence and the doc comment must be corrected to disclose it, not left claiming the opposite.

### Non-blocking notes

- `evaluation-2.md` is untracked and the measurements.md preview-row fix is uncommitted at this HEAD. Both need committing before delivery.
- The PR body must still carry the owner-ruling-2 section, the RowCapReadPathsSpec race section, and the note that paging time-outs and page-2+ limit errors now show curated text instead of "Pipeline execution failed". I could not verify these before the PR exists.
- No gate defect: no report in this chain claims or relies on mtime ordering.
