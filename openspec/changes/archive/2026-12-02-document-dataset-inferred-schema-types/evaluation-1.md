## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD 724641328418d5d68960fc3b4572a30e84765b34 against live-resolved base 7b07fac3d812fb6f1533dd561ad3eabe2a47d2f3.
Commits: 8fdd81bda (red; message states "Committed with --no-verify: the pre-commit jest run is red by design", allowed by C12), acc21e0f6 (docs), 724641328 (note constant moved into canonicalColumnTypes.ts).

### Phase 1: Spec Review — FAIL
- AC "keep the behaviour": PASS. There is no diff under `backend/`, `frontend/` or `shared-test-fixtures/`, and `helio-mcp/src/inferredSchemaSeam.test.ts` is unchanged (`git diff --name-only` over those paths: 0 files). The only edit to `schemas/sources/data-source.schema.json` is the top-level `description`.
- AC "live repro": PASS. In `.concertino/runs/HEL-1771/evidence/.concertino/scratch/HEL-1771/` I checked the saved bodies (`body-rows.json`, `body-empty.json`: integer/timestamp/boolean/string/float columns, with 2 rows and with `rows: []`), `create-rows.json`/`create-empty.json`, `list.json` and `repro-table.md`. Every cell of the table matches the saved responses: with rows, n_int is float and occurred_at is string; with `rows: []` every column keeps its declared type. The declared column was recorded from `GET /:id/schema`: `schema-rows.json`/`schema-empty.json` exist in the lane scratch dir and match. However they were not copied into the evidence dir (see suggestion).
- AC "document in 4 tool descriptions + schema description": PASS. read.ts:114 (list_data_sources), :318 (get_dataset_schema), :360 (get_workspace_context), write.ts:91 (create_data_source) and the schema description all carry it. The wording is accurate against schema-inference spec :295 ("once the column holds values", "an empty column lists its declared type") and design.md's citation that inferredSchema is rewritten on every row write.
- AC "test pins the doc text, red first, with mutations": PASS (see Phase 2 re-run).
- AC "HEL-1942 closed as duplicate": Delivery-phase step for the orchestrator. Not yet due.
- Constraint C1: honoured.
- FAIL item (task/artifact mismatch): `tasks.md:20` marks done "3.1 Add the shared note constant in helio-mcp/src/tools/inferredSchemaNote.ts". That file does not exist; the constant lives in `helio-mcp/src/tools/canonicalColumnTypes.ts` (commit 724641328). `design.md:28` (Decision 1) names the same non-existent module. So a completed task does not match what was implemented, and the planning artifacts do not reflect the final implementation. These artifacts get archived.

### Phase 2: Code Review — PASS
Gates, run fresh by me in WORKTREE_PATH (logs in `/home/matt/Development/helio/.concertino/scratch/HEL-1771/eval-*.txt`):
- `npm run lint`: exit 0 (zero warnings).
- `npm run format:check`: exit 0.
- `helio-mcp` `npm run typecheck`: exit 0.
- Root jest (covers helio-mcp, `--maxWorkers=3`): 95 suites / 1035 tests passed, including `inferredSchemaNote.test.ts` and `inferredSchemaSeam.test.ts`.
- Backend seam specs: `sbt -J-Xmx3g "testOnly ...InferredSchemaSeamSpec ...PagingSeamSpec"` with the lane DB gave 9 succeeded, 0 failed.
- `frontend` restPagination tests (the one frontend reader of data-source.schema.json): 74 passed. `npm --prefix frontend run build`: exit 0.
- `check-openspec-hygiene`, `check-spec-structure`, `check-schema-drift`: clean.

Mutations, re-run by me against the current head (after the constant moved). Each one was restored with `git checkout`, and the tree is clean afterwards. Log: `/home/matt/Development/helio/.concertino/scratch/HEL-1771/eval-mutations.txt`.
- a1 list_data_sources note removed (read.ts:114): only that test red.
- a2 get_dataset_schema (read.ts:318): only that test red.
- a3 get_workspace_context (read.ts:360): only that test red.
- a4 create_data_source (write.ts:91): only that test red.
- b constant gutted to " materialized": all 4 tool tests red.
- c schema pointer `GET /api/data-sources/:id/schema` removed: only the schema test red.

Other checks:
- File sizes: write.ts is 1189 lines at base and 1189 at head, so it did not grow (Fix-in-PR rule honoured). read.ts went from 362 to 365, canonicalColumnTypes.ts from 23 to 34, and the new test is 62 lines. No file crosses ~400 lines.
- One shared constant, so the wording is DRY. The test reads the real `listTools()` output rather than the constant, which makes it meaningful. It has a non-empty guard. No dead code, no `any`.

### Phase 3: UI Review — PASS
The trigger matched only because `schemas/**` changed. The edit is a single JSON-schema `description` string, which no UI renders. Its only frontend reader is `restPagination.guard.test.ts` (reads `$defs.RestPagination`), and that passed. The frontend build passes. No browser flow can observe the change, so I did not start dev servers.

### Overall: FAIL

### Change Requests
1. `openspec/changes/document-dataset-inferred-schema-types/tasks.md:20`: change the path `helio-mcp/src/tools/inferredSchemaNote.ts` to `helio-mcp/src/tools/canonicalColumnTypes.ts`. The task should read along the lines of "Add the shared note constant `INFERRED_SCHEMA_TYPES_NOTE` to helio-mcp/src/tools/canonicalColumnTypes.ts".
2. `openspec/changes/document-dataset-inferred-schema-types/design.md:27-28` (Decision 1): same correction. Replace "a small new module `helio-mcp/src/tools/inferredSchemaNote.ts`" with the actual location, `helio-mcp/src/tools/canonicalColumnTypes.ts`. Note briefly that it was co-located there so write.ts stays at its base line count.

### Non-blocking Suggestions
- Persist `/home/matt/Development/helio/.concertino/scratch/HEL-1771/schema-rows.json` and `schema-empty.json` (the `GET /:id/schema` responses behind the table's "declared" column) next to the other repro files in the evidence dir. Then list them in `repro-evidence.md`'s file list, so the table's declared column is backed by a saved response.
- `mutations.txt` records the pre-move run. Consider replacing or appending it with the post-move re-run from `eval-mutations.txt` (identical outcomes).
