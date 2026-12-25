## Evaluation Report — EVAL_CYCLES=0 (evaluation-3.md)

Reviewed head `e398cbfbec179d6480a0b38da946a96c0c1eecfd`, base `e401f67d52ca020068380a2b207eea1065a3bda0` (resolved live).

### The delta since evaluation-2
- `git show --remerge-diff 3d40b0de5` is empty: the merge of HEL-583 has no hand-made resolution.
- Outside `openspec/`, the PR's own diff differs from the one I passed at `4949589ce` only by the three test files of `e398cbfbe`.

### Phase 1: Spec Review — PASS
Issues: none.
- Both sides of the merge are present. `CreateSourceEnvelope` sets `rowCapNotice = schema.readNotice.orElse(...)`, `SchemaShells.created` leaves that field alone, and the JSON schema holds HEL-583's `readNotice` beside this change's `if`/`then`.
- The three spec deltas are synced into `openspec/specs`.

### Phase 2: Code Review — PASS
Issues: none.

**Multi-file notice.** The new GCS and S3 route tests create a prefix source over five files with a 2-row cap and assert the exact `rowCapNotice` text beside the single list. They are real guards: `r3-mutation-notice-dropped.txt` shows both failing when the notice is dropped (read, not re-run). They cover a prefix; a glob is not driven through the route, but it reaches the envelope through the same `readNotice` field.

**The CI failure.** The cause given is right.
- CI log: `SourceConfigEditRoutesSpec` starts at 06:26:02 and `WideSchemaStepClaimSpec` at 06:27:16 in the same shard, inside the unit's 80 s limit.
- `r3-shard-probe.txt` shows 2,097,792 bytes still held in the shared pool and the same 4 failures. `r3-shard-fixed.txt` shows 0 held and no failure.

**Other unread streamed answers in tests this PR adds or changes: none.** I read every request in them.

| Spec | Finding |
| --- | --- |
| `SourceConfigEditRoutesSpec` | every config edit that answers 200 reads its body. Two checks look at the status only: a rename, whose list is of ordinary size, so it opens no claim and answers whole; and a 400, which is a whole body and closes the unit at once |
| `CreateEnvelopeWireSpec`, `BigQueryCreateRouteSpec`, `GcsCreateRouteSpec`, `S3SourceRoutesSpec` | every answer is read with `responseAs` |
| `SchemaJsonStreamSpec` | drives no route |

This PR also makes BigQuery, GCS and S3 creates streamed. A test elsewhere that leaves one unread cannot hold the pool, because those creates never open the schema unit.

Check by running: with `HEL924_TEST_GROUP_COUNT=1`, the five route specs ran in one JVM directly before `WideSchemaStepClaimSpec`, which started 9 s after the first of them. All 26 tests passed. `SourceConfigEditRoutesSpec` followed by `WideSchemaStepClaimSpec` alone also passed (14).

Gates run by me on this head:

| Gate | Result |
| --- | --- |
| `sbt testOnly`, 67 suites: this diff's specs, the BigQuery/GCS/S3 and `MultiObject*` service and connector specs, `WideSchemaStepClaimSpec` | 682 passed, 0 failed, 0 cancelled |
| `sbt testOnly`, HEL-583's `ObjectUnion*`, `ObjectGlobSpec`, `ObjectStorage*` and `AwsSigV4QuerySpec`, 7 suites | 47 passed, 0 failed, 1 cancelled (a heap measurement) |
| frontend jest, `features/sources` | 89 suites, 841 passed |
| root jest, `helio-mcp/src/tools` | 66 suites, 600 passed |
| `npm --prefix frontend run build` | exit 0 |
| `lint`, `format:check`, `typecheck`, `check:scala-quality`, `check:openspec`, `check:spec-structure`, `check:schemas`, `check:helio-mcp-types` | pass |

Not run on this head: the full backend suite, the full jest suites and e2e. PR CI has to cover these.

### Phase 3: UI Review — PASS (carried over)
Not re-run. This PR's own frontend and main backend changes are the same as in the live run of evaluation-1, apart from one doc comment. The merged HEL-583 UI was not exercised here.

### Overall: PASS

### Non-blocking Suggestions
- none
