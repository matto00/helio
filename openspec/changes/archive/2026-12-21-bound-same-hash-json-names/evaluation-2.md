## Evaluation Report — Cycle 2 (evaluation-2.md)

Reviewed commit: `d0e87edb26c381ba97192e05c5c731a65bad5259` against `origin/main` `e40b09aee`. Re-review of the diff since `3b48a24d8` (cycle 1).

### Phase 1: Spec Review — PASS

All three change requests from cycle 1 are resolved.

1. **ColumnClassifier header set.** `ColumnClassifier.scala:44` is now a `java.util.HashSet`, and line 60 is back to `nonBlank.distinct.size`. A red run on the old code is saved (`red-run-cycle2-classifier.txt`: 1,016 ms against 134 allowed). Mutation m38 is caught.
2. **Insight pack old-vs-new.** `SameHashUnchangedSpec` now compares 200 seeded heads with the replaced rule: data keys, values, citation order and ids, with names longer than `maxCellChars`. Mutation m37 is caught by it and by the `RowColumnOrder` test.
3. **Evidence text.**
   - The m09 row of `mutations.md` now names the three tests in its file.
   - `measurements.md` now says 277 and 12.7, matching its output file.

Other checks:
- Task 3.6 is done in `shards.md`. Its per-shard numbers add up to 14,122 succeeded, 16 canceled, and match the verbatim lines in `shard-summaries.txt`. It discloses the one failure in the first s1 run (the Jackson test) and the rerun.
- The only change outside `backend/src` and the change directory is still the API-contract skill. The `CLAUDE.md`, `CONTRIBUTING.md` and `concertino.config.json` lines in the cycle-2 diff came from the merge and are not in the diff against `origin/main`.

### Phase 2: Code Review — PASS

Gates run fresh by me at `d0e87edb2`. The sbt project path line names this worktree.

| Run | Result |
| -- | -- |
| `domain.engine`, `domain.insights`, `services.firstrun`, `services.sources`, `api.routes.sources`, `api.routes.firstrun` | exit 0, `Tests: succeeded 3157, failed 0, canceled 10` |
| `SameBucketWorkSpec` and `NewDatasetColumnOrderSpec`, 6 times in fresh JVMs with 3 busy loops at `nice -n 19` | 6 x exit 0, 17 of 17 each, the Jackson test included |

I did not rerun the other shards. Since my cycle-1 runs, production code changed only in `ColumnClassifier` and, as indentation only, in `DataSourceCsvTextCreateOps`. Both are in my run above, and the executor's full sharded run covers the rest.

`DataSourceCsvTextCreateOps.scala:122-155` is now indented clearly; the diff is whitespace and braces only, and the logic is unchanged. This takes up my cycle-1 suggestion.

**The question put to me: does warming Jackson on the measured names hide a real per-request cost?**

No. It is a one-off cost per JVM, and it is not a Jackson cost. My own probes ran in fresh JVMs with `-Xlog:stringtable=debug`. Output: `/home/matt/Development/helio/.concertino/runs/HEL-2212/evidence/.concertino/scratch/HEL-2212/eval2/jackson-growth.txt` and `jackson-eval.txt`; source: `K.scala` in the same folder.

| Names | First same-hash parse in a fresh JVM | Then a different same-hash set |
| -- | -- | -- |
| 8,192 | 27 ms | 10 ms |
| 16,384 | 1,013 ms | 18 ms |
| 32,768 | 1,030 ms | 32 ms |
| 65,536 | 1,054 ms | 58 ms |
| 131,072 | 1,078 ms | 84 ms |

- The first-parse cost is flat at about 1 s from 16,384 to 131,072 names. It does not grow with the names.
- Every run logs `Table imbalanced, rehashing called` from the JVM's string table, at the moment the first parse ends.
- The same cost and the same log line appear with Jackson's `INTERN_FIELD_NAMES` and `CANONICALIZE_FIELD_NAMES` turned off. A plain `String.intern` loop over the same names also costs 996 ms the first time, then 10 ms for a different set.
- So it is the JVM string table switching once to its alternative hashing. In JDK 21 that switch is permanent for the process. After it, any new set of chosen names parses in linear time, including a new name set in a long-running JVM.

In production, a backend process pays about 1 s once, the first time it meets such names. It does not pay it per request, and the cost does not grow with the reply.

Warming on the same names hides nothing the step itself does. It also fixes the flake in the s1 run. The cycle-1 warm-up used 8,192 names, too few to make the table switch inside a JVM whose table was already large, so the switch landed inside the measured call.

### Phase 3: UI Review — N/A

No `frontend/**`, `ApiRoutes.scala`, `schemas/**` or canonical `openspec/specs/**` file changed.

### Overall: PASS

### Non-blocking Suggestions

- `SameBucketWorkSpec`, JSON-to-CSV test: warming on a different same-hash set of the same size (for example `names.map("q" + _)`) would show directly that a fresh name set is cheap once the table has switched, as the table above does. The current warm-up is correct as it is.
- `JsonFlattener.LevelEntry` creates its `ArrayBuffer` for every distinct name (carried over from cycle 1).
- At delivery, write on the ticket that the 30-second limits do not cover this CPU work (design D9). Add that the JVM's string table costs about 1 s once per process when it first meets such names.
