## 1. Red first (committed before any implementation)

- [x] 1.1 Seam specs through APIs that exist today: REST `inferSchema`, source preview, and an engine load of a REST source, each given one 2,000-character key over 17,000 fields, expect the read-limit refusal (assert on `Left` / `SourceReadLimitException`, never on an OOM). Include a many-rows batch, and thousands of empty-object children.
- [x] 1.2 Allocation: a refused batch allocates a small fraction of its name text (`AllocationProbe`, same file as HEL-2203's `backend/src/test/scala/com/helio/testsupport/AllocationProbe.scala`, copied unchanged). Display name of a 4,000-character key allocates under 1 MB. Give each await over a minute: one inference takes about 16 s on today's code, and it must fail on the assertion, not on a timeout.
- [x] 1.3 Run them on today's code, save the runner's output verbatim as `red-run.txt`, commit specs and output.

## 2. Implementation

- [x] 2.1 `SourceReadLimits`: the 64-character allowance, the limit (`MaxNestedNameExcessChars` = 4,194,304), the distinct total (`MaxResponseBytesCeiling`), the counted length (6 / 2 / 1, D1), the message and its `isLimitError` prefix.
- [x] 2.2 `JsonFlattener.detectMapPaths` per D2, returning `Either`; keep its rule documentation true. `leaves`' hashed dedupe (D5a).
- [x] 2.3 `SchemaInferenceEngine` (`fromJson`, `inferSchemaFromRows`) returns `Either`; linear `displayName` (D5).
- [x] 2.4 REST and SQL drivers, `SourceRefreshPreviewOps.previewHead`, one shared helper in `EngineSourceLoadOps` (D3). No file past 400 lines; `RestApiConnectorDriver` must not grow past it.
- [x] 2.5 Update existing specs for the return types through one helper; change no expected value.

## 3. Proof

- [x] 3.1 Old-vs-new on seeded generated batches (design "Proof of unchanged output"), including display names (Greek final sigma, capitals, separators at the ends) and empty top-level keys; old code kept as test fixtures.
- [x] 3.2 Boundary: cost exactly at the limit loads with schema, preview and row columns equal; one more character is refused on all three with the same text. The same boundary with a key of control characters, and one with quotes and backslashes. The boundary of the distinct total, exact on both sides, including names at the last depth level, and many rows sharing the same names (counted once). A batch refused by classification alone (literal `a.b` hiding a nested one, D2) is refused by all three too. A flat batch with a very long key and many keys is not refused.
- [x] 3.3 Route level: preview, refresh and infer answer 422; create answers `fetchError`; a run's engine load fails with the exception whose message names the source (the run record reports that message as is, through the existing `SourceReadLimitException` handling). The key is in none of them.
- [x] 3.4 `measurements.md`: (i) 16 inferences at once, each at the limit, once with a 4,000-character CJK key and once with a key of one CJK character and control characters, each through the schema, its response JSON and the UTF-8 bytes, under `-Xmx1536m` with 256 MB of other live data held; the same with 16 flattened row batches held as engine rows and written as JSON. (ii) one read of about 930,000 four-character fields in one object (the most the default limits admit), flat, and nested under a parent as long as the distinct total allows at that count, with letters, CJK, one CJK plus capitals, and one CJK plus control characters; and the fewest-fields, longest-name shape at the same total. Also 1,000 rows sharing 930 names at the allowance. Record the CPU count and Java version. (iv) the counts of the real Sleeper player dictionary (public GET `https://api.sleeper.app/v1/players/nfl`, once, saved to scratch, or a generated object of the same shape if it cannot be fetched): it must pass the bound. (iii) the added time on 25,000 rows × 60 nested fields. Pass: (i) none of the 16 runs out of memory; (ii) every nested shape completes one read under `-Xmx1536m` if its flat twin does; (iv) accepted; (iii) under 25% of flattening's own time. If (i), (ii) or (iv) fails, stop and report: the number is a design decision, not the executor's.
- [x] 3.5 Mutations, each caught by a named test, recorded in `mutations.md`: per-row counter instead of per-batch; classification not charged; limit off by one; object names not counted; a caller's refusal dropped; the 64 allowance removed; the control-character weight removed; the quote and backslash weight removed; the distinct total removed; the last depth level not counted; names counted per row instead of once in the distinct total; quadratic display name; `ListMap` dedupe restored.
- [x] 3.6 (merged origin/main at `b0e998b59`, HEL-2203: took its `immutable.HashMap` fold in `leaves`, kept `RestRootSelector.read` and `available` with our `Either` in `inferFromPage`, `rowsForConfig` with `flatMap(previewHead)`; adapted `RestRowShapeCornersSpec` through `unwrap`; focused specs 4,019 passed, all 16 `testFull` shards green, collision mutation re-run on the merged fold) Merge origin/main (HEL-2203), re-run the flattening, inference, preview, REST, SQL and engine load specs; then `sbt testFull` in shards.

## Standing Constraints

Full text: `/home/matt/Development/helio/.concertino/scratch/driver/prompts/p2205.txt` (read it; it binds).

- [C1] Never read or print any .env file or dump an environment; servers only via start-servers.sh; never copy trees holding env files.
- [C2] Quoted heredocs only.
- [C3] No pkill/pgrep/killall; exact PIDs only; stop servers with stop-servers.sh.
- [C4] jest 3 workers, Playwright 2, `nice -n 19 sbt -J-Xmx3g`.
- [C5] Bash timeout 600000; sbt testFull in small shards, never backgrounded past the timeout.
- [C6] Budget exhausted means escalate.
- [C7] The auditor merges only via merge-pr.sh with --match-head-commit, never --auto.
- [C8] No prod, release, concertino sync or MCP deploy.
- [C9] No claude.ai session link in PRs or commits.
- [C10] Stop every process you started by exact PID, sbt servers included.
- [C11] Known CI flakes get one named rerun; a second failure parks.
- [C12] Red run committed before implementation, raw runner output as .txt; mutations; full spec files.
- [C13] Scratch only in the main checkout's .concertino/scratch/HEL-2205/; TMPDIR for hooks is /tmp/claude-1000/s/763503473032/scratchpad/HEL-2205.
- [C14] Lane DB helio_hel2205 only, DATABASE_URL exported in every command that touches a DB.
