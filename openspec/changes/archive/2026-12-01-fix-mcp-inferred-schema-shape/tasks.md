## Lane constraints

Driver constraints C1-C14 in `/home/matt/Development/helio/.concertino/scratch/HEL-1940/lane-constraints.md` bind
every task (never read .env files, quoted heredocs, exact PIDs only, lane DB `helio_hel1940`, scratch in the main
checkout, red first, ANTHROPIC_API_KEY empty, no deploy).

## Standing Constraints

- [C1] The inferredSchema seam fixture is the exact GET /api/data-sources route body (paged envelope {items,total,offset,limit}, never DataSourcesResponse), consumed by helio-mcp with placeholder substitution only.

## 1. Probe (decides the approach)

- [x] 1.1 Start lane servers on the lane DB; attempt 8 separate creates (csv, rest_api, sql, static, text, pdf, image, dataset); record raw `GET /api/data-sources` `inferredSchema` per type in evidence `probe-inferred-schema.md` (verify: all 8 listed, each array/object/absent/other or exact create error)
- [x] 1.2 If any created type is object/absent/other, or none could be created, STOP and raise ESCALATION with options + recommendation (verify: no implementation commit before an answer)
- [x] 1.3 Capture BEFORE `get_workspace_context` (concise + full) from real helio-mcp against the lane backend into evidence (verify: two files present)

### Backend

- [x] 2.1 Add the backend seam spec writing `shared-test-fixtures/data-sources/source-list-inferred-schema.json` as the route's paged body (route-level or `PagedResult` via `PaginationProtocol`, never `DataSourcesResponse`), non-empty schemas, schema-validated (verify: spec green, fixture regenerates byte-identical, has items/total/offset/limit)

### Frontend

- [x] 3.1 n/a (helio-mcp only) - verify `git diff --stat` touches no `frontend/` file

### Tests

- [x] 4.1 Add the helio-mcp seam test reading the backend fixture unmodified (placeholder substitution only) as the `listDataSources` response; run it on unfixed code and commit the red output as .txt (verify: red .txt committed before any fix commit, or hook refusal documented)
- [x] 4.2 Fix `types.ts` (`DataSourceResponse.inferredSchema` -> field array, doc comment) and `context.ts` reading; update `context.test.ts` and `contextBudgetFixture.ts` input shape (verify: seam test green; helio-mcp typecheck/lint/full test suite green)
- [x] 4.3 Goldens byte-identical (verify: `git diff --exit-code helio-mcp/src/__golden__`)
- [x] 4.4 Consumer audit (helio-mcp/src and helio-mcp/e2e) of every helio-mcp read of a listed source's `inferredSchema`; create/infer path and `helioApi.ts` untouched (verify: audit list in evidence; `git diff --stat helio-mcp/src/helioApi.ts` empty)
- [x] 4.5 Mutations: revert the context.ts read to `.fields`; make the backend fixture empty; drop `.map` type mapping - each must turn the seam test red (verify: mutation transcript in evidence)
- [x] 4.6 Capture AFTER `get_workspace_context` (concise + full) against the lane backend (verify: two files; non-zero field counts where the probe showed fields)
