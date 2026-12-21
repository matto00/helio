## Evaluation Report — Cycle 2 (evaluation-1.md)

Reviewed commit 706771865a86796f621a33345eb7a73de3a7d82e against a7ba9e3e5. First review, whole change.

### Phase 1: Spec Review — FAIL
- "parsing SHALL NOT throw" and "SHALL leave no process or temporary file behind" do not hold when the waiting caller is interrupted again while the child is being killed (CR 1).
- C3 asks for a test plus a mutation per bound. The parent-side bounds on the child's output have none (CR 2).
- C4 in step: one living doc still says 2 GiB (CR 4). Everything else is in step: both deploy paths, Dockerfile, check and self-test, `docs/deployment.md`, `helio-env-vars`, source comments, and the two memory delta specs.
- Acceptance criteria otherwise met. Tasks match the code. No scope creep.

### Phase 2: Code Review — FAIL

Gates I ran on 706771865:

| Gate | Result |
|---|---|
| formats, CSV, inference, DataSource, container flags specs | 360 passed |
| `domain.engine.*`, `services.sources.*`, `domain.connectors.*` | 3,872 passed, 13 cancelled; the ones I looked at are env-gated measurement specs |
| source and CSV route, first-run, draft-preview specs | 519 passed |
| `npm test` | 1,384 root + 13,480 frontend passed |
| the 34 hook steps between lint and `npm test` | all exit 0 |
| root `eslint .` | 24 errors, all in gitignored `scripts/concertino`: the CON-313 claim is true |

Not run: the full backend `testFull`. I ran the packages the diff reaches; the rest is left to CI.

CSV loader: I compared base and branch on 400,000 random files (quotes, ragged lines, CR/LF/CRLF, BOM, blank lines). Run rows and inferred schemas are identical in every case. Preview differs only by the cut to header width (115,887 cases). Consumers: `SourceDetailPanel.tsx` maps cells by header index, so extra cells were never shown; `helio-mcp` passes the preview through and types it only as `string[][]`; no schema covers it. Nothing needs the extra cells.

Image, built from this worktree and removed afterwards: at `-m 3g`, with the percentages from the image's own ENTRYPOINT, MaxHeapSize is 1610612736 and InitialHeapSize 1073741824. `types_snappy` and `types_zstd` give `rows=3`. The CI step's loop exits 0 on good files and 1 when the first file fails. No temp dir is left in the container. Timeout arithmetic is right: 1481 s worst case, 1541 s with headroom, 1680 s limit; clamps 1560 + 40 = 1600 s.

Mutations, my own choice, in a detached worktree since removed. Red as they should be (14): env clear, semaphore 2, ErrorFile flag, footer check b, CsvLimits width, loader cut-off, preview cut-off, NDJSON early stop, temp-dir delete, watchdog, 1 MiB decode stack, parse-layer header width, UTF-8 check for JSON and NDJSON. Survived (4): the three parent-side output checks (CR 2), and out-of-memory found only as a cause (suggestion 1).

Also probed: 6 concurrent callers never ran two children; a wrong class path gives the curated message.

Issues: CR 1 to CR 4.

### Phase 3: UI Review — N/A
The `openspec/specs/**` and frontend triggers do not match any changed file, and no route changed. No servers started.

### Overall: FAIL

### Change Requests

1. **A second interrupt escapes `parse` and leaks the temp dir.** `ParquetChildProcess.scala`, `awaitChild`'s `case _: InterruptedException` calls `p.waitFor(2, SECONDS)`, which throws again if the thread is interrupted during it. `InterruptedException` is not `NonFatal`, so `ObjectFormatParser.parse` throws. The `finally` in `runHoldingSlot` has the same `waitFor` ahead of `deleteTree(dir)`, so a throw there skips the delete.
   Measured: 60 interrupted parses, 30 of them with repeated interrupts; 27 threw `java.lang.InterruptedException` and 27 `helio-parquet-*` dirs were left in /tmp. No process was left. Cloud Run's disk is memory.
   Fix: wait for the killed child without being interruptible (remember the flag, restore it at the end) in all three kill paths, and put `deleteTree` in its own `finally`. Add a test that interrupts repeatedly until the caller returns, and asserts `Interrupted`, no throw, no process and no temp dir.

2. **The parent's checks on child output have no test.** In `ParquetRows.rowsOf` I removed the `overValueBudget` call, the row cap and the cell cap together; every spec stayed green, because the child's footer checks answer first. The spec says the output "SHALL be counted and capped like any untrusted JSON before it is parsed". These are the only checks when the child's footer figures understate its output (nested groups are values the footer does not count).
   Fix: a test-only child main that exits 0 after printing a chosen JSON array, and three cases (values, rows, cells over a small cap) asserting the limits message. Record a mutation for each.

3. **The temp-dir assertions race between test JVMs.** `ParquetChildProcessSpec` (lines 77, 117, 129) and `ParquetHostileFileSpec` (line 71) read every `helio-parquet*` entry in the shared /tmp, so another JVM's live child fails them. With `HEL924_TEST_GROUP_CONCURRENCY=4` the formats specs failed in 3 of 3 runs (3, 2 and 3 failures). CI runs 2 groups at once, and its shard 0 holds `ParquetHostileFileSpec` and `ObjectFormatEnvelopeSpec` in different JVMs, so this can go red there. Another worktree on this machine can cause it too.
   Fix: make the assertion see only this test's own dirs, for example a temp-root field in `Settings` that specs point at a fresh directory. Keep the temp-dir-delete mutation red. Prove it with the formats specs green three times at `HEL924_TEST_GROUP_CONCURRENCY=4`.

4. **Stale memory statement.** `.claude/skills/helio-api-contract/SKILL.md:48` still says "25% of the 1,536 MB heap of the 2 GiB container". Change it to 3 GiB.

### Non-blocking Suggestions
1. `ParquetChildMain.classify`: replacing the out-of-memory cause walk with a check of the top exception alone left every test green, because the direct-memory fixture throws it unwrapped. `classify` is already `private[formats]`; a one-line unit test on a wrapped `OutOfMemoryError` covers it. MINOR.
2. The scaladoc of `ObjectFormatParser.textFirst` says it applies the JSON value budget; it only checks UTF-8. MINOR.
3. `hostile_direct_snappy.parquet` is 3.4 MB, and the brief asked for small fixtures. A 70 MiB string of one repeated byte needs that much in snappy, so I accept it.

### Unproven
- The new CI step has not run on GitHub. Its commands and its failure behaviour are proved locally.
- The full backend suite on this commit was not run by me.
