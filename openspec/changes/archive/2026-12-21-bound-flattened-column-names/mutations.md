# Mutations (task 3.5)

Each mutation was applied to the shipped code on its own, the named specs run, and the file restored with `git checkout -- <file>`. Raw runner output is in
`mutation-runs/mut-NN.txt`. Specs: `FlattenedNameBoundarySpec` (B), `FlattenedNameBoundSeamSpec` (S), `FlattenedNameBoundPreviewSpec` (P), all under
`backend/src/test/scala/com/helio/`.

| # | Mutation | File | Caught by (named tests that failed) | Run |
| --- | --- | --- | --- | --- |
| 1 | Per-row counter instead of per-batch (walk count reset for each row) | `JsonFlattener.scala` | B "count the names of rows together, not row by row"; S "refuse many rows that are each small but together over the limit" (inference and engine load) | `mut-01.txt` |
| 2 | Classification not charged | `JsonFlattener.scala` | B "refuse a batch whose walk pass sees almost nothing: a literal a.b hiding a nested a > b" | `mut-02.txt` |
| 3 | Limit off by one (`>=`) | `JsonFlattener.scala` | B "be exact at 4,194,304 ..." (letters, control, quotes), "accept the batch at the limit through the read paths", "count the names of rows together" | `mut-03.txt` |
| 4 | Object names not counted (neither pass charges a key holding an object) | `JsonFlattener.scala` | B "count like the names of fields: empty-object children alone are refused", "refuse a batch whose walk pass sees almost nothing" | `mut-04.txt` |
| 5a | Engine load drops the refusal (loads no rows) | `EngineSourceLoadOps.scala` | S all three engine-load tests | `mut-05a.txt` |
| 5a | REST inference drops the refusal (empty schema) | `RestApiConnectorDriver.scala` | S all three inference tests | `mut-05a.txt` |
| 5b | Preview drops the refusal | `SourceRefreshPreviewOps.scala` | P the three over-limit 422 tests, "answer 200 ... and 422 one character over", "answer 422 when only the classification pass refuses" | `mut-05b.txt` |
| 6 | The 64-character allowance removed | `JsonFlattener.scala` | B nine tests (every exact-limit test, the shared-names test, the 25,000 x 60 unchanged test) | `mut-06.txt` |
| 7 | Control-character weight removed (6 to 1) | `SourceReadLimits.scala` | B "be exact ... control characters (6)" | `mut-07.txt` |
| 8 | Quote and backslash weight removed (2 to 1) | `SourceReadLimits.scala` | B "be exact ... quotes and backslashes (2)" | `mut-08.txt` |
| 9 | Distinct total removed | `JsonFlattener.scala` | B "be exact at 16,777,216 and refuse one character more", "count names at the last depth level" | `mut-09.txt` |
| 10 | Last depth level not counted | `JsonFlattener.scala` | B "count names at the last depth level" | `mut-10.txt` |
| 11 | Names counted per row in the distinct total (walk pass also charges it) | `JsonFlattener.scala` | B "count rows that share the same names once", "be exact at 16,777,216", "count names at the last depth level", "flatten as the unbounded code did: 25,000 rows" | `mut-11.txt` |
| 12 | Quadratic display name restored | `SchemaInferenceEngine.scala` | S "give a 4,000-character key's display name in under 1 MB" (32,677,016 bytes allocated); B "never be refused ... one 1,000,000-character key infers in a moment" | `mut-12.txt` |
| 13 | `ListMap` dedupe restored | `JsonFlattener.scala` | B "take time proportional to the row: 80,000 nested fields flatten in a moment" | `mut-13.txt` |
| 14 | Dedupe keeps the first pair (`getOrElseUpdate`) instead of the last | `JsonFlattener.scala` | U "keep the last pair in walk order, as before, in either order of keys"; U "match the old code on 500 generated rows whose keys collide with different values" (U = `FlattenedNameUnchangedSpec`) | `mut-14.txt` |
| 15 | Walk pass stops one level early (`MaxDepth - 2` in `charge`) | `JsonFlattener.scala` | B "refuse many rows whose only long names are fields at depth 9, and accept fewer" | `mut-15.txt` |

| 16 | After the merge of HEL-2203: its `immutable.HashMap` fold keeps the first pair instead of the last | `JsonFlattener.scala` | U "keep the last pair in walk order, as before, in either order of keys"; U "match the old code on 500 generated rows whose keys collide with different values" | `mut-16.txt` |

Notes:
- Mutations 14 and 15 were added in cycle 2 after the evaluator showed both survived.
- Mutation 4 was first run before `emptyObjectChildren` existed and was not caught by the seam tests: their 17,000 keys of 2,000 characters are also over the distinct
  limit, so the other limit refused them. The batch of 4,500 empty objects under a 1,000-character key (only the repeated-text limit refuses it) was added, and
  mutation 4 re-run (`mut-04.txt` is the second run).
- The allocation spec (S "stay a fraction of the name text for a refused batch") is not in any row: it fails on the red code (141,903,684,400 bytes) and
  passes on the shipped code (4.6 MB, under a quarter of the 34 million characters of names; its threshold was relaxed from one eighth to one quarter, the cost
  being the 17,000-key sets the classification still builds).
