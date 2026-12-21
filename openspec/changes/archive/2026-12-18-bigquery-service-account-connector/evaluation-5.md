## Evaluation Report — Cycle 5 (evaluation-5.md)

Reviewed HEAD `1688a8cc6f625efe7bb4b860a44e7b696044531f` (delta `550993eb8..1688a8cc6`, base `a7ba9e3e5`, still origin/main). This is the one extra round after evaluation-4.

### Phase 1: Spec Review — PASS
Issues: none.
- The delta holds three main files, two spec files, evaluation-4.md (unaltered) and three evidence files. No drive-by change.
- "The token never reaches an error" now holds on every route probed (below).

### Phase 2: Code Review — PASS
Issues: none blocking.

**CR A (table type echoed): fixed.** `BigQueryReader.scala:134-137` repeats only VIEW, EXTERNAL, MATERIALIZED_VIEW or SNAPSHOT. With my stub returning the token as the type, the error is "this is not a base table". The other eight probes gave the same results as in cycle 4: token redacted or fixed text.

**CR B (unbounded digit strings): fixed.** `parsed` (`BigQueryTypes.scala:71`) refuses over 1200 characters before `trim`. It is the only place a cell string becomes a number: `int64`, `numeric` and `micros` all call it.
- 2,000,000-character strings (nines, zeros, a fraction, spaces, negative) take at most 9 ms per scalar cell for all seven type names; it was 37 s. As a column in a row, inside a record or repeated twice, at most 37 ms.
- 50,000 cells of exactly 1200 digits take about 1 s in total.
- The 1200 limit is right. The widest FLOAT64 by digit count (largest subnormal, 767 digits, 1076 characters, 1077 signed), the largest FLOAT64 and a 77-digit BIGNUMERIC all decode exactly.
- A bare JSON number is not parsed by this class (`natural`, `case other`). spray-json parses it and refuses a 1,000,000-digit one ("Number too long").

**Comments:** the three corrected comments and the new ones match the code. HEL-2203 does cover the parse-failure log line.

**Mutations** (in a throwaway worktree, since removed; the delivery tree was not touched):
- Both main files at `550993eb8`: 3 tests fail (token echo, long strings, edge of the limit).
- `BigQueryTypes.scala` at `b79449401` (limit 1024): the edge test fails.
- These match `red-cycle4.txt` and `red-cycle4-exact-float.txt`.

**Gates run at this HEAD**
- Backend `domain.*`, `services.sources.*`, `api.routes.sources.*`, `api.routes.googlesheets.*`: 339 suites, 5537 passed, 0 failed, 13 canceled. The 13 are opt-in measurement tests that need an environment variable.
- format:check, scala-quality, openspec, spec-structure, repo-integrity, schemas, no-credential-leak: exit 0.
- Lint: exit 1, with 0 files outside `scripts/concertino/` (CON-313). Both commits disclose `-n` for that reason.

**Not re-run:** the other backend packages, jest, typecheck, frontend build, e2e, migration-versions and ci-sbt-guard. The delta touches none of their files; they passed at earlier HEADs of this branch. CI at last look: 13 pass, 17 pending, 0 failed, so CI must finish before merge.

### Phase 3: UI Review — N/A
No trigger path changed since the cycle-3 UI and e2e checks.

### Overall: PASS

### Non-blocking Suggestions
- A bare JSON number with a huge exponent (`1E2147483647`) passes through `natural` unbounded. BigQuery documents every scalar as a string, and decoding it costs nothing, so no change is asked here. I did not trace what later code does with it.
- A malformed row cell still gives a failed Future instead of a `Left` (carried over).
- A zero with a huge exponent is null for FLOAT64/NUMERIC (carried over).
