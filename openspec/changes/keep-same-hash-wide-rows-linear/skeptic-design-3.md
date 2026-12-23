## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed: ticket.md, proposal.md, design.md, tasks.md, specs/same-hash-wide-rows/spec.md (untracked in the worktree), and
skeptic-design-1.md / skeptic-design-2.md, against the live code at HEAD 3d483a317c88075cdbaf85956f30953c76f4b27e (= main).
Lane constraints and the driver brief p2234.txt read in full.

### What I verified (with evidence)

- **Spawn guard**: `assert-cwd.sh` -> `READY ambient=/home/matt/Development/helio branch=bug/same-hash-wide-row-consumers/hel-2234`.
- **Round-2 CR1 (D7 fixture): addressed.** D10 now uses y = 0.1, 0.2, 0.3 in row order (0.6000000000000001 forwards, 0.6
  reversed) and requires the test to assert that the two orders differ. Checked against the code:
  `OutputSummaryReducer.computeAggregate` "sum" is `nums.foldLeft(0.0)(_ + _)` in row order (OutputSummaryReducer.scala:32),
  so reversing a group's rows changes the printed double. `groupAndAggregate:43-45` sorts categories afterwards, so the
  sort-mutation half also has a real signal.
- **Round-2 CR2 (S1 order masked by `indexMap ++`): addressed.** D9 adds an empty-index pivot with at least 5 value columns,
  and D10 says the S1 mutation is judged on it. Checked that an empty index is legal: the PivotStep companion comment says
  "`index` stays optional (empty = one group)", and `indexFields.zip(keyValues).toMap` on an empty index is the empty map,
  whose `++` returns the right-hand map as it is (per round 2's EmptyMap.concat reading). PivotStep.scala:110,125,152 match the
  design's description.
- **Round-2 CR3 (R1 is a write): addressed.** D8 now makes R1 admissible only if each timed run asserts full success (status,
  outcome, rows written) inside the timed block, and the executor confirms the run rate limit and the dedupe/auto-run guards
  admit the warm-up plus 3 runs. Otherwise R1 becomes a named service-level probe. `belowHashedMap` still documents "`request`
  must be idempotent" (RequestCpu.scala:43-44). It rethrows the request's own failure after it prints the ratio
  (RequestCpu.scala:59), so an in-block success assertion does turn a cheap rejection red.
- **Round-2 CR4 (`Map.from`/`.toMap` rebuild a LinkedNameMap): addressed.** D2 now states the limit and cites
  immutable/Map.scala:210-222. Task 1.1's patterns now include `.toMap`, `Map.from` and `Map(...: _*)` applied to an engine row
  after a step. Each hit is recorded in or out of scope, and the PR names the out-of-scope ones.
- **Round-2 CR5 (contradictions): addressed.** D4 and task 2.5 now say "S3/S4", and D4 says that S2 is D5's measure, which
  builds nothing. D8 puts the proof-to-site table in measurements.md, as task 3.3 does. The `OutputSameHashRoutesSpec`
  precedent was removed. P6 now names a public entry point. `InsightContextBuilder.pack` (:67) is public and reaches the
  private `rowJson` (:186) via `headJson` (:175). D3's S6 check runs on the truncated names.
- **Site table re-checked against main**:
  - `RunExecutorSuccessOps:46` and `RunSucceededWritesChain:91` hold the `JsObject(rowMap.map { ... anyToJsValue(v) })` rebuild.
  - `PipelineRowJson.rowToJsMap:23` is `row.map`, and its nested-map case at :48 is `m.map`.
  - `JsonTextLength.ofRow` is `chars(JsObject(row.map{...}))`. D5's per-entry sum reproduces `of(JsObject)`'s own formula
    (`2 + (n-1)` plus `string(k) + 1 + of(e)`, JsonTextLength.scala:30-31), so it is equal for every row.
  - `SampleRowJson.encode:33` is `row.map`.
  - `RowColumnOrder.orderWith:26` builds a `VectorMap`. Its header comment confirms that spray parses a stored row into a
    `TreeMap`, so the parse on R2's read path is not a hidden quadratic.
  - `InsightContextBuilder:187` is `.toMap`.
  - `OutputSummaryReducer:43` is `Vector.groupBy`.
  - `columnStats` already uses a `java.util.HashMap`.
- **No hidden name-keyed quadratic on the run's schema path found by a spot check.** `git grep` over
  `backend/src/main/scala/com/helio` for `.keySet` / `.keys.to*` / `fields.keys` found:
  - `PipelineSchemaDrift.diff` (immutable maps by name), which is only on the analyze path (PipelineAnalyzeReads:140), not
    the run.
  - Otherwise config and protocol key sets.

  Task 1.1's wider search remains the real check, and R1 would expose any site it misses.
- **Owner ruling respected.** No refusal, limit or error is added anywhere. `MaxSameHashNames` is only a switch that chooses
  the map class. There is no migration and no API or schema change, which matches the ticket and the brief.
- **ACs covered by tasks.**
  - AC1 ("linear, before and after, 16,000, median of 3"): tasks 1.2-1.4 and 3.3.
  - AC2 (byte-identity proved by a test that fails if order changes): tasks 3.2 and 3.4, with each D10 mutation designed to
    fail.
  - AC3 (no refusal): the non-goals and the spec scenario.
  - The HEL-2248 same-run ratio is used, with no millisecond wall (D8). Red runs are committed as .txt first (task 1.3, C12).

### Verdict: CONFIRM

The five round-2 change requests are each addressed in the artifacts, and the revision introduces no new contradiction or
blocking ambiguity. The notes below are non-blocking. The evaluator should check the first one at the final gate.

### Non-blocking notes

- **Crowded-path correctness has no explicit task.** The spec scenario "No refusal" requires that the step and every consumer
  "succeed with the same values as for ordinary names". The probes P1/R1 assert success and cost, not content. Add to task
  3.2 a content-equality check that a crowded pivot's row equals, as a map (`==`), the row today's `HashMap` code builds for
  the same input. Include an index-field clash, where the value column must win. A crowded branch that drops index fields or
  loses a clash would otherwise pass every gate. The evaluator should check this against the spec scenario.
- **D3 duplicates an existing helper.** `SourceReadLimits.tooManySameHash(names)` (SourceReadLimits.scala:175) already answers
  "more than `MaxSameHashNames` distinct names on one hash code", with a `java.util.HashMap` of hash to `TreeSet`. D3's
  planned `SameHashCrowding` counts `##` per name, including duplicates. Two distinct pivot values can print the same
  `colName`, and two long names can truncate to one key (S6). A duplicate-counting switch could then route a non-crowded row
  to `LinkedNameMap` and change its field order. Reusing `tooManySameHash` (or counting distinct names, as it does) removes
  both the edge case and the duplicate code.
- **If R1 or R2 stays red after the fix**, the remaining cost is an unlisted site on that path. Find it and put it in scope
  (or record it as out, with its measurement). Do not widen the route probe's fraction after the fact. The fraction is fixed
  from the ordinary control, as D8 says.
- R1's source has 16,000 rows of same-hash *cell values* (not names), so the source-side 8-per-hash name refusal does not
  apply. The static payload or row cap for that fixture still needs checking before the probe is written.
