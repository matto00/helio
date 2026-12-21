## Evaluation Report — Cycle 7 (evaluation-7.md)

Reviewed HEAD `3757064383fa8e01899013d86b2372c1d582461d`: the merge of main `d8f5cd794` (HEL-578) into `c60870cce`. origin/main is still `d8f5cd794`. Our own commits since evaluation-6 hold reports only.

### Phase 1: Spec Review — PASS

Issues: none.

- **Nothing lost.** The merge commit equals git's automatic merge (its remerge diff is empty). In each of the four shared files, our added and removed lines are the same against the new main as against the old one, and main's are the same against our branch.
- **Specs agree.** HEL-578 changes `container-jvm-memory`, `source-read-limits` and adds `object-storage-format-parse`. We change `connector-brands`, `connector-registry` and add `bigquery-connector`. No spec file is shared, and ours states no container memory or heap figure that main's move to 3 GiB at 50% would make wrong.
- **Migrations.** Main adds none. Its newest is V165, ours is V167, and no other remote branch has a V166 or later.

### Phase 2: Code Review — PASS

Issues: none blocking.

**The four files read together**

- `build.sbt`: google-auth 1.27.0 and parquet-hadoop 1.13.1 with its `commons-pool` exclusion are both declared.
- `LocalJvmHeap`, for test and run options: `CI` unset gives `-Xmx3g`, `CI=true` gives none, `HELIO_TEST_JVM_XMX=2g` gives `-Xmx2g`, and an invalid value fails naming the variable.
- `SourceReadLimits`: main changed one comment (same 1,536 MB heap, new percentages); ours adds the BigQuery row cap. Limits are unchanged, and a BigQuery read still claims its rows from the shared pool.
- Connectors `README.md` and the API contract: main's object-parsing section and 3 GiB figure sit beside our BigQuery text without contradiction.

**Classpath.** I exported main's and the branch's compile, runtime and test classpaths: 255, 255 and 285 jars, the same jars and versions on both sides. google-auth therefore adds nothing. Declaring it does move three jars earlier (google-auth-oauth2-http, httpclient, httpcore). None of them shares a class with any other jar on the runtime classpath, so the order has no effect.

**No other disagreement found.** HEL-578's parser has no caller in a connector yet, and does not touch BigQuery code. Its one visibility change (`JsonValueScan`) and its CSV and inference changes do not reach the BigQuery path.

**Gates run at this HEAD**

- Backend `domain.*`, `services.sources.*`, `api.routes.sources.*`, `api.routes.googlesheets.*`: 348 suites, 5643 passed, 0 failed, 13 canceled (opt-in measurement tests). This includes all seven HEL-578 format specs, its two CSV specs, and the BigQuery specs.
- Backend `infrastructure.persistence.*` and the draft-preview routes: 149 suites, 1217 passed, 0 failed.
- e2e hel527 and hel2181 against the merged backend: 7 passed.
- format:check and 14 `check:*` steps, including cloud-run-cpu, migration-versions and schemas: exit 0.
- Root lint: exit 1, with 0 files outside `scripts/concertino/` (CON-313).

**Not re-run:** the other backend packages, jest, typecheck, frontend build, helio-mcp, the other e2e specs, and the Docker image build with HEL-578's Parquet read check. CI at last look: 12 pass, 18 pending, 0 failed, so CI must finish before merge.

### Phase 3: UI Review — N/A

Main brought no file under `frontend/`, `e2e/`, `helio-mcp/` or `schemas/`, and ours are unchanged since the evaluation-6 UI review. The seven e2e tests above confirm that the form still works on the merged app.

### Overall: PASS

### Non-blocking Suggestions

- Two comments in `SourceReadLimits.scala` (on `DefaultRowCap` and `rowCap`) still say "a REST or SQL source"; BigQuery uses both too. This comes from our change, not the merge.
