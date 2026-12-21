## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed: `95dfe22ad5ebe6266883421171019a9a4ebc97af` against the live base `b0e998b594f6868d9edc98e5ec956bab6333ff71` (still the head of `origin/main`).

### What I verified (with evidence)

My output is in the main checkout's `.concertino/scratch/HEL-2205/skeptic-final/`: `focused.txt`, `probe.txt`, `maps.txt`, with sources in `src/` and `src2/`.

**AC1: bounded before the names are built, and no key in the error. Met.**
- `JsonFlattener.detectMapPaths` charges a name's length before it builds the string, in both passes. The counters belong to the batch.
- Inference measured on the shipped classes, per-thread allocation:

  | Batch | Allocated | Result |
  | -- | -- | -- |
  | 20,000-character key, 20,000 children (the ticket's shape) | 2.6 MB | refused |
  | 2,000,000-character key, 20,000 children | 2.4 MB | refused |
  | 1,000 rows, 3,000-character key, over ten levels deep | 8.3 MB | refused |
  | 10-character key, 20,000 children | 52.4 MB | accepted |

- The refusal is one constant string. The internal exception carries no message and does not leave the object. The run error adds only the source's name.

**AC2: one limit on every path. Met.**
- I listed every production use of `leaves`, `flattenJsObject` and `jsRowToRow`. All go through `detectMapPaths`: REST inference (saved and inline), SQL inference, preview, and the engine load for REST, SQL and BigQuery.
- The `*Unclassified` helpers have no production caller.
- Refusals reach the existing mapping: 422 on the routes, `fetchError` on create, `SourceReadLimitException` for runs and the source sample.
- In my generated accepted batches, the schema columns and the row columns were the same set each time.

**AC3: unchanged output. Met.** I compared the shipped classes with `JsonFlattener` and `SchemaInferenceEngine` taken from the base commit by `git show` (package renamed), not with the lane's own fixture.
- 6,000 mixed batches with empty keys, dotted keys, control characters, lone surrogates and nesting past the depth limit; a third of them with very long keys. 4,934 were accepted, and map paths, leaves, order and JSON text were identical. Whole schemas were compared on the batches without very long keys, and were identical.
- 1,066 were refused. An independent count that builds the strings agreed with every decision: no batch over a limit was accepted, and none under both limits was refused.
- 4,000 map-heavy batches (3,715 with map paths): map paths, leaves and whole schemas identical.
- 300,000 random display names over all of UTF-16: no difference.

**AC4: red tests that do not exhaust memory. Met.** `red-run.txt` is raw runner output: 11 assertion failures on the old code, no out-of-memory error. The 16 mutation logs in the change dir are byte-identical to the runner files in scratch, and each has failing tests.

**Gates.**
- I re-ran the focused specs, the route spec included: 20 suites, 195 passed, 0 failed. One was cancelled: an existing heap measurement that only runs on request.
- `check:scala-quality` and `check:openspec` are clean.
- I read the executor's 16 full-suite shard logs on the merged tree rather than repeating them: 0 failed, 0 aborted.
- The worktree was clean before I wrote this file. I started no server.

**UI:** not applicable, no frontend change.

### Verdict: CONFIRM

### Non-blocking notes
1. **The cost of the limit on large nested reads.** An 80-field row with names such as `payment_method_options.customer_balance.bank_transfer.requested_address_types_1` (about 80 characters) passes at 2,500 rows and is refused at 5,000. A pipeline run needs a raised row cap to reach that, but inference and preview count every row of the reply. The approved design accepts this, and the message names the way out. It is the most likely support question after release, so it belongs in the release note.
2. `files-modified.md` leaves out `RestRowShapeCornersSpec.scala` and still lists `AllocationProbe.scala`, which is now on main through HEL-2203.
3. Design D4 says the message is matched "on a fixed prefix". The code matches the whole string, which is stricter and correct.
