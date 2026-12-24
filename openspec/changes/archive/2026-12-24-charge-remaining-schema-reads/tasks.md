## Standing Constraints

- [C1] No HEL-2215 limit, pool size, heap or margin is loosened (352 MB pool, 750,000 columns, 1.10, `-Xmx1536m` test heap). Stop and report if a claimed path's measured peak exceeds its charge at 1.10, or a Sleeper-sized analyze or list is refused on an empty pool.
- [C2] Red first: raw runner output of 1.2-1.4 committed as `.txt` in `red-evidence/` before implementation code.
- [C3] No migration, no wire change (bodies byte-identical), create/config-edit shape untouched (HEL-2240).
- [C4] Synthetic wide rows only; every "Sleeper" figure says so.

## 1. Red first and measurements (before implementation)

### Tests

- [x] 1.1 `inventory.md`: every read of `data_sources` on this base (repository methods, their callers, raw SQL), what it uses, and its planned class.
- [x] 1.2 Whole-parse count spec over every route family of the inventory with a seeded wide source; run on main, commit red.
- [x] 1.3 Heap red on main at the test heap: every design D9 run (concurrent 2- and 5-step analyzes, context-analyze, `assemble`, 3-wide lists).
- [x] 1.4 List baseline on main (time, statements) for 200 narrow, 1 wide, 3 wide; prototype the bucket statement, fix N, report the 60 s deadline margin.

## 2. Implementation

### Backend

- [x] 2.1 D1 list-free row projection, explicit insert projection, `fromDomain(ds, columns)`, written lists on row-op answers, fallbacks explicit, duplicates deleted; test helper for stored lists.
- [x] 2.2 D2 set-based size and projected read with the three scopes; equality with the whole parse (unknown type, nullable, astral names, bad shape, grew).
- [x] 2.3 D3/D4 `StoredSchemaLists` with the floor, `SchemaUnit.openFor`; create and dry-run callers moved, secondaries in the same claim.
- [x] 2.4 D4 analyze, concise, baseline, capabilities, expression validation, `schemaAtNode`, `analyzeProposal` reads under one claim.
- [x] 2.4b D4 `SchemaShell` generalised; full analyze, context-analyze, capabilities, `analyzeProposal` streamed on `schemaHold`; derived-vector charge; own-charges rule.
- [x] 2.4c D4 drift compared in SQL, differences streamed back and charged, pinned to `PipelineSchemaDrift.diff`; drift arrays streamed.
- [x] 2.5 D4 context-analyze admission (statement-count spec still green); `assemble` on the batched read and `pipelineDetail` analyzing once, both with the 20,000-column rule.
- [x] 2.5b skeptic-design-4 notes 1-4, 6, 7: own-charges rule also for claims through `unit.sqlRowsClaim`; baseline counted before the drift stream opens the unit; within the floor list and drift read in one transaction (no version 503); derived charge taken step by step; `compute`'s transient as a phase; `assemble` reads ordinary pipelines within the floor per pipeline.
- [x] 2.6 D5 page transaction with version check, bucket read, strict and chunked answers for the list route.
- [x] 2.7 D5 rename response; D6 file refresh and the three config-edit sites, with the saved-but-503 message.
- [x] 2.8 D7 patch-set resolver charge, held lists reused by later edits, shared list JSON, undo, streaming fingerprint.
- [x] 2.9 D8 guard spec with allowlist; `inventory.md` final.
- [x] 2.9b `.claude/skills/helio-api-contract/SKILL.md`: the HEL-2215 bullet names the newly covered routes, their 503/422 answers and the omissions.
- [x] 2.10 Split any file this change grows past ~400 lines; verify `wc -l`.

## 3. Verification

### Tests

- [x] 3.1 Claim specs: full pool refuses wide (503) and serves ordinary (200: analyze, context, create, 200x100 list); too wide 422; patch sets of three Output creates, two wide renames, and a rename plus an Output in both orders; a rename of one wide source plus an Output over another (422, not 503); drifted baseline with two deriving steps, and a wide baseline over an ordinary list; saved config edit with a full pool; pool restored on success, failure, disconnect and mid-stream change, growth and delete.
- [x] 3.2 Heap and list measurements after, same harness, every D9 pass condition; body and journal peaks recorded; `measurements.md`.
- [x] 3.3 Mutations each turn a spec red: list back in `*`, claim dropped, release dropped, `updated_at` check dropped, floor removed, a new allowlist-breaking read.
- [x] 3.4 Byte-identity specs: list (every kind, strict and chunked), rename, file refresh (previous list), config edit, the four streamed analysis bodies, workspace context, patch-set states and fingerprints.
- [x] 3.5 Backend suite in shards on the lane DB, all green; `changed-files.md` written. (Stage 5, final code: 15,050 green in 8 shards, shard 4 rerun after a statement-label fix.)
