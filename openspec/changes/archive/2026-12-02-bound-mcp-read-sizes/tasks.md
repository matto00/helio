## Standing Constraints

- [C1] Red first: fixture + per-tool size-budget and paging tests are committed failing (output as .txt) before any
  implementation; each guard then gets a mutation proof.
- [C2] Never cut serialized text: shorten by whole entities; every shortened response carries the page marker.
- [C3] No backend change; internal callers of HelioApi list methods keep their page sizes.
- [C4] No file grown past ~400 lines; every touched description <= 4096 chars.
- [C5] Converted existing tests keep their intent (design D10b); golden diff confined to `truncation`.

### Tests (red first)

- [x] 1.1 Add `src/testing/readSizeFixture.ts` (40 sources, 70 pipelines, 200-row dataset) with stubbed HTTP
- [x] 1.2 Measure base text size of each tool/mode/resource on it; record vs ticket numbers in evidence/base-sizes.txt
- [x] 1.3 Add size-budget tests (<= cap, default args) for all four tools, both context modes and the resource
- [x] 1.4 Add paging-completeness tests (follow `next` until absent: every id once) for each tool
- [x] 1.5 Add marker, lean-shape, explicit-large-limit, oversized-entity, oversized-floor, >200-sources-no-loop and
  description-length (<= 4096) tests
- [x] 1.6 Run the new spec files at base, commit the red output as .txt before implementation

### MCP server

- [x] 2.1 Add `src/responseCap.ts` (cap constant + env, `fitToCap`, page-marker builder)
- [x] 2.2 Move list/row tools to `src/tools/readLists.ts`; keep registration order and existing behaviour otherwise
- [x] 2.3 `list_data_sources`: default limit, `lean`, fit + marker (HelioApi default untouched)
- [x] 2.4 `list_pipelines`: limit/offset/lean, client-side slice, paged envelope + marker
- [x] 2.5 `get_dataset_rows`: default limit, fit, cap-adjusted `nextCursor` (verify server nextCursor semantics first)
- [x] 2.6 Add `src/contextPage.ts`; wire offsets into `get_workspace_context` and the resource; extend `truncation`
- [x] 2.7 Default context budget = cap; keep the env override; regenerate golden files and explain the diff
- [x] 2.8 Update the five descriptions (incl. the resource) and README (defaults, cap, marker, params)
- [x] 2.9 `scripts/verifySupport.ts`: read `list_pipelines` `.items`; confirm `scripts/verify.ts` unaffected

### Tests

- [x] 3.1 Convert per D10b: context.realistic.test.ts:291-345, context.test.ts:183-199,
  contextRequestBudget.test.ts:131-160 + goldens, server.test.ts; list any other in the PR
- [x] 3.2 Mutation proofs: disable fit, drop marker, wrong nextCursor, ignore offsets: each turns a test red
- [x] 3.3 Full helio-mcp suite, lint, typecheck, format green; record after-sizes in evidence/after-sizes.txt
