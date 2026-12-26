## Evaluation Report — EVAL_CYCLES=1 (evaluation-2.md)

Reviewed: `618953e4e5a646d1be19c2030c27a99e732c2ceb` against live base `92dcc42bf` (origin/main). This round's diff is `69e8474a6..618953e4e`;
the rest was reviewed in evaluation-1.

### Phase 1: Spec Review — PASS

Issues: none. AC 4 now holds when rows arrive while the page is open. `changed-files.md` and `mutations.md` match this round's changes.

### Phase 2: Code Review — PASS

**Change request 1 (names sharing one hash code): resolved.** `ColumnCounts.structPaths` is now a `TreeSet` built straight from the
`java.util` set. My bodies through the real route on the lane backend:

| body | bytes | `replace` | switch of that source | `incremental` |
| --- | --- | --- | --- | --- |
| 50,000 empty objects, different hashes | 1,900,003 | 200, 410 ms | 422, 211 ms | 422, 267 ms |
| 50,000 empty objects, one hash | 1,900,003 | 200, 318 ms | 422, 221 ms | 422, 224 ms (was 6,445) |
| 65,536 nested paths, one hash | 974,291 | 200, 244 ms | 422, 169 ms | 422, 140 ms (was 11,027) |
| 98,304 nested paths, one hash | 1,620,432 | 200, 242 ms | 422, 190 ms | 422, 209 ms |
| two rows of 25,000, one hash | 1,900,005 | 200, 271 ms | 422, 179 ms | 422, 221 ms |
| 25,000 same-hash keys under a map path | 950,079 | 200, 138 ms | 200, 118 ms | 200, 111 ms |

Previews of the `replace` sources took 89 to 159 ms.

Other places where a sender's names or paths reach a hashed collection, checked over the whole change:

- `mapPaths.asScala.toSet`: map paths are counted as columns, and the same-hash limit is checked before this line. Bounded.
- `PipelineRowJson.jsRowToRow` and `SchemaInferenceEngine.fieldsAndUntyped`: keyed by column names, bounded per delivery by that limit and
  over all deliveries by `ColumnMerge.violation`.
- `ColumnMerge`, `StoredShape`, `IncrementalFacts`, `WebhookPlan`, `KnownPaths`, `WebhookShapeCodec`: sorted sets or maps throughout; the
  conversions keep them sorted.

None is unbounded.

**Change request 3 (the switch's recheck): resolved.** `WebhookIncrementalSwitchRaceSpec` covers the restart with the new payload's price and
shape, and the `503` with `Retry-After` after three attempts. `mutation-8` shows both failing without the check.

**Suggestions taken:** a switch writes the name only when the request has one, and answers with the stored name; the spec holds the row lock
to force the order, and its red run shows the lost rename. The row cap is tied by `webhook-stored-rows-cap.json`, asserted on both sides.

Gates, run fresh by the evaluator on this head:

| Gate | Result |
| --- | --- |
| Backend: webhook, stored-schema and config-edit specs, all of `domain.engine`, `RlsPolicyGuardSpec` | 141 suites, 2,539 passed, 0 failed, 9 canceled |
| `npm test` | 1,427 and 13,924 passed |
| lint, typecheck, format:check, frontend build | pass |
| schema drift, openspec, scala quality, tokens, e2e types | pass |

I did not repeat the full `sbt testFull`. My own full run on `69e8474a6` had 15,827 passed and 0 failed, and this round's production change is
one collection type, one optional name and one hook, all inside the specs above. The executor's log reports all 8 shards exiting 0 on this
round's code; that is its claim.

### Phase 3: UI Review — PASS

Ports 6038 / 8945, database `helio_hel606`. `hel606-incremental-sync` and `hel604-webhook-source`: 6 of 6 passed.

**Change request 2 (switch without confirmation): resolved.** Repeating the steps of evaluation-1: with the page open at 0 rows and 3 rows
delivered, the switch shows "The 3 stored rows stay until the next delivery, which removes them all", the page shows 3 rows, and the stored
mode does not change until it is confirmed. Focus lands on Cancel, and Escape closes the question with nothing changed. When the count cannot
be read, the page shows "Failed to read the stored rows" and the mode is unchanged. No console error in the normal flow.

Servers stopped with `stop-servers.sh`; the probe user was deleted by exact id; no webhook payload or state row is left in the lane database.

### Overall: PASS

### Non-blocking Suggestions

- None.
