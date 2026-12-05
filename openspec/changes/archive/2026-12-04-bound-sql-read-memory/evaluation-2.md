## Evaluation Report — Cycle 2 (evaluation-2.md)

Reviewed HEAD `d20962c2afdc8e14eefcffc31f82d70497276be3`. The review base was resolved live with `resolve-review-base.sh` (exit 0): `bbf7e3311`. The cycle-2 delta is the one commit `d20962c2a` on top of `6e487baf1`, which cycle 1 reviewed.

The delta touches 5 files. Nothing else changed:
- `SqlReadLimitSpec.scala`
- `SqlRowReaderSpec.scala`
- `measurements.md`
- a new `evidence/mutation-finish-vs-deadline-no-cas-run.txt`
- `evaluation-1.md`, committed byte-identical to the report cycle 1 wrote.

No production file changed.

### Phase 1: Spec Review — PASS

Unchanged from cycle 1. The delta touches only tests and evidence, so every acceptance criterion, task and constraint verified in evaluation-1.md still holds.

### Phase 2: Code Review — PASS

**The four cycle-1 change requests:**
1. **CR1: fixed.** `SqlRowReaderSpec.scala:5-6` now imports `com.mysql.cj.exceptions.CJPacketTooBigException` and `com.mysql.cj.jdbc.exceptions.PacketTooBigException` at the top of the file. Lines 95-96 use the bare names.
2. **CR2: fixed.** `SqlReadLimitSpec.scala:12` imports `java.net.InetAddress`, and line 35 uses `(String, InetAddress) => Boolean`. A grep for an inline qualified name in both specs (anything other than an `import` or `package` line) finds nothing.
3. **CR3: fixed.** The `measurements.md` W rows now match `evidence/after-heap.txt` exactly:

   | Shape | AFTER |
   |---|---|
   | W1 | 117.7 |
   | W2 | 64.1 |
   | W4 | 32.1 |
   | W5 | 72.1 |
   | W6 | 14.7 |

   - The decision-rule bullet says "117.7 max, W1".
   - The D4 table shows R3 est 67.5 and R5 est 112.4.
   - No outcome moves: every W shape is still refused at or below 192 MB, and both D4 conditions still hold for R3 and R5.
4. **CR4: fixed.** `evidence/mutation-finish-vs-deadline-no-cas-run.txt` records the mutation `state.set(Finished)` against the current `SqlRowReaderSpec`. Result: 13 passed, 1 failed. The failing test is exactly the deterministic spec, "report a deadline, not a success, when the timer fires during the call that ends the result", which fails with `Success.failed`. That matches the cycle-1 code reading.

**Gates (fresh, lane DB `helio_hel1963`, `nice -n 19 sbt -J-Xmx3g`):**
- `testOnly com.helio.domain.connectors.*`: 922 passed, 0 failed, 2 canceled. The 2 canceled are the gated `SqlReadHeapSpec` measurements. This shard covers both edited specs.
- `npm run check:scala-quality`, `check:openspec`, `format:check` and `check:no-credential-leak`: all exit 0.

The engine/routes shard (545 passed) and the sources shard (463 passed) from cycle 1 were not re-run. No production file and no file they compile against changed.

### Phase 3: UI Review — N/A

No UI-affecting file changed.

### Overall: PASS

### Non-blocking Suggestions

- `measurements.md` still has 0.1-0.2 MB differences from `evidence/after-heap.txt` in a few admitted-shape peaks: R3 33.0 vs 32.9, R6 45.1 vs 45.3, R7 47.6 vs 47.7. No condition changes. For example, R6 condition 1 is 90.6 >= 1.10 x (45.3 - 3.0) = 46.5. Align them if the doc is touched again.
- The cycle-1 non-blocking suggestions still stand and none is required:
  - a compare-and-set to FINISHED in `SqlRowReader`'s `finally` before `task.cancel`;
  - the "30 seconds" scaladoc in `SqlConnectorDriver.scala`;
  - the "provisional sizes" wording in `SqlReadShapesSpec`;
  - aliased imports for the `java.lang` qualifiers in `FakeStreamingJdbc`;
  - CI weights for the new suites.

### Addendum: merged head

Re-verified at HEAD `1198c2f3937ed562724b4fac613fdee0dc4119b3`. That HEAD is `8fdcb4f54` (which commits this report) merged with origin/main `1c0faea99` (HEL-1983, which splits route, protocol and model files). The review base was re-resolved live as `1c0faea99` (exit 0).

- **The merge brought in only main's changes.** `git diff 1198c2f39^2 1198c2f39` (merged head against its main parent) lists only this branch's files. These are the same 48 files as the `bbf7e3311...d20962c2a` branch diff, plus `evaluation-2.md`.
- **The branch's own files are unchanged.** `git diff d20962c2a HEAD` over every file the branch touches is empty.
- **Gates at the merged head** (lane DB `helio_hel1963`, `nice -n 19 sbt -J-Xmx3g`):
  - `testOnly com.helio.domain.connectors.*` plus `SqlReadLimitMessagesSpec`, `SqlSourceReadLimitEngineSpec` and `SourceReadLimitsSpec`: 944 passed, 0 failed, 2 canceled. The 2 canceled are the gated heap specs.
  - `npm run check:scala-quality`: exit 0.

Overall at the merged head: **PASS**.
