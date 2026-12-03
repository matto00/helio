## Context

- `src/tools/read.ts` (372 lines) registers the four tools as thin pass-throughs: `guarded()` returns
  `JSON.stringify(value, null, 2)`. `list_data_sources` sends no `limit`, so the server's `Page.Default.limit` (200,
  `backend/.../domain/model/pagination.scala`) applies. `list_pipelines` takes only `tag`; `GET /api/pipelines` is an
  unpaginated array. `get_dataset_rows` sends `limit` only when given (server default 200, max 500); the server
  pages rows with `seq > cursor` (`DataSourceRepository.scala:1046`).
- `contextBudget.ts` `applyBudget` only REPORTS size (`structuralFloorExceedsBudget`) against
  `DEFAULT_BUDGET_BYTES` (env `WORKSPACE_CONTEXT_DEFAULT_BUDGET_BYTES`, default 200,000); nothing is ever shortened.
- `HelioApi.listDataSources(limit = 200, ...)` is also used by `listSourceObjects` and the context fan-out.
- Agent limit (premise-validation.md): Claude Code 2.1.333 caps an MCP result at `MAX_MCP_OUTPUT_TOKENS` / a
  server flag / 25,000 tokens, converts at 4 chars per token (truncates at 100,000 chars), does not count results
  under half that (~50,000 chars), and separately saves large results to a file at a threshold we could not find in
  the bundle; the ticket shows a 57 KB result was saved to file, so that threshold is below 57 KB.

## Goals / Non-Goals

**Goals:** every default response of the four tools and the resource is under one cap on a ticket-scale workspace and
on any workspace; every shortened response says so and gives the next-page arguments; lean list modes; descriptions
that point at paging. **Non-Goals:** backend pagination or fan-out cost (HEL-979); dropping concise structure
(HEL-1766 follow-up ticket); other read tools; changing JSON formatting; deploy.

## Decisions

**D1 One response cap: 25,000 characters.** `src/responseCap.ts` exports `READ_RESPONSE_CAP_CHARS` (env
`HELIO_MCP_READ_RESPONSE_CAP_CHARS`, positive integer, else 25,000). Measured as `.length` of the exact text block the
tool returns (UTF-16 units, the unit `coreSize` already uses). Reasoning: 25,000 is half the ~50,000-char level below
which Claude Code does not even count, a quarter of its truncation point, and under the unknown file-save threshold
(< 57 KB) with margin for other MCP clients and multi-byte text. The context's `DEFAULT_BUDGET_BYTES` defaults to the
same cap: the context's effective limit is `WORKSPACE_CONTEXT_DEFAULT_BUDGET_BYTES` when set (an explicit operator
choice), else the read cap; the spec's "cap" for the context means that effective limit. Alternative rejected: 50,000 (too close to the
unknown save threshold).

**D2 Fit by whole entities, never cut text.** A pure helper `fitToCap(entities, render, cap)` returns the longest
prefix whose rendered envelope (markers included) fits, at least one entity when any remain; if that one entity
alone exceeds the cap the envelope carries `oversizedEntity: true` (only case the cap is exceeded). Binary search or
incremental measure is the executor's choice; it must measure the real final text, markers included.

**D3 Page marker, in the response.** Each paged tool response gets a `page` object:
`{returned, total, offset, stoppedBy: "end" | "limit" | "cap", next?: {<exact args>}, note?}` where `next` is
present iff more remain and holds the exact argument values for the next call (`{offset}` / `{cursor}` /
`{dataSourceOffset, pipelineOffset}`), and `note` is one sentence ("N of M returned; call again with offset: K").
Existing top-level fields keep their meaning (`limit` echoes the effective page size).

**D4 list_data_sources.** Tool default `limit` 10 (calibrated in 1.2 so a default page of fixture sources is <= 80%
of the cap; lower it if the measurement says so), `offset`, `tag`, new `lean: boolean`. Lean item:
`{id, name, type, tag?}`. Fetch the requested page from the server, then fit. `HelioApi.listDataSources`' own default
(200) is unchanged so `listSourceObjects` and the context are unaffected.

**D5 list_pipelines.** New `limit` (default 20, same calibration), `offset`, `lean`; slicing is client-side over the
server array (after `tag`). Response becomes `{items, total, offset, limit, page}` instead of a bare array:
**a shape change**, chosen to match `list_dashboards`/`list_data_sources` and because a bare array cannot carry the
marker. Lean item: `{id, name, tag?, lastRunStatus}`.

**D6 get_dataset_rows.** Tool default `limit` 50 (same calibration). If fitting drops trailing rows, `nextCursor`
becomes the last returned row's `seq` (server is `seq > cursor`) and `page.stoppedBy: "cap"`; otherwise the server's
`nextCursor` is passed through. `total` is unchanged. Executor confirms the server's `nextCursor` equals the last
returned row's seq before relying on it.

**D7 Workspace context pages.** `buildWorkspaceContext` still assembles everything (fetch cost unchanged), then a new
`contextPage.ts` pages it: non-paged sections (agentContext, dashboards, pipelineShapes, connectors and any other
top-level section) always kept; then data sources from `dataSourceOffset`, then pipelines from `pipelineOffset`,
each in existing order, added while the EMITTED text fits the budget: `JSON.stringify(context, null, 2).length`
with `truncation` included, i.e. exactly what `jsonResult` and the resource (`server.ts:102`) emit, not the compact
`coreSize`. `truncation.estimatedSizeBytes` reports that emitted length (re-measured once after it is filled in).
Paging totals and `next` are computed over the ASSEMBLED set only: sources past the context's own 200-source fetch
(`contextBuild.ts:171`) stay in `paginationTruncatedResources`, and the page note points at `list_data_sources`
with `offset: 200`; next offsets never point past the assembled set (no empty-page loop). `truncation` gains `page: {dataSources:
{offset, returned, total, nextOffset?}, pipelines: {...}, next?: {dataSourceOffset, pipelineOffset}, note?}`;
`applied` becomes true when detail was omitted OR a page is short; `structuralFloorExceedsBudget` now means the
non-paged sections alone exceed the budget; one source or pipeline is still returned when any remain. The spec names
this as the second (and last) flagged case in which the cap is exceeded, beside D2's single oversized entity.
Because sources fill first, a full-mode first page may hold zero pipelines; the description and PR say so. Tool gains the two
offset params (non-negative int, default 0). The resource returns the first page in default mode. Concise omits
exactly what it omits today. Golden files are regenerated and the diff explained in the PR.

**D8 Descriptions.** The five touched descriptions (`list_data_sources`, `list_pipelines`, `get_dataset_rows`,
`get_workspace_context`, and the `helio://workspace/context` resource in `server.ts:86-92`, which must state it is
the first page) each states default page size, the cap, the `page` marker and
the parameters; all stay <= 4096 chars (a new test asserts it for these tools); `get_workspace_context` has ~835 chars of headroom (3261 now): replace the now-false "~25 sources / ~43 pipelines
can exceed this tool's byte budget" sentence rather than appending. Existing description tests
(inferredSchema note HEL-1771, HEL-1414 warnings wording, stepTypeDocs) stay green unchanged.

**D9 Files.** `read.ts` must not pass ~400 lines: move the three list/row tools to `src/tools/readLists.ts`; new
`src/responseCap.ts`, `src/contextPage.ts`. Any other file grown past ~400 is split in this PR.

**D10a Shape-change consumers.** `helio-mcp/scripts/verifySupport.ts:96-101` parses `list_pipelines` as an array
(unchecked `parse<T>`, so typecheck will not catch it): update it to read `.items`. `scripts/verify.ts:193-215`
reads `pipelineShapes` (a non-paged section): confirm unaffected and note it.

**D10b Existing tests: conversion rule.** Each converted test keeps its original intent, noted in the test:
`context.realistic.test.ts:291-345` (never-breadth `toHaveLength`, `full.pipelines[i]` vs `concise.pipelines[i]`,
`concise < DEFAULT_BUDGET_BYTES`/`> 150_000`): never-breadth becomes "follow next offsets, every id exactly once",
never "pass a huge budget"; detail-omission/index comparisons may pass a large budget explicitly with a comment why.
`context.test.ts:183-199` (structuralFloorExceedsBudget) moves to the new non-paged-sections meaning.
`contextRequestBudget.test.ts:131-160` (byte-identical goldens, HEL-1619 C1): the golden diff must be confined to
the `truncation` object; entities stay byte-identical. `server.test.ts` tool-list/shape checks updated for the
new params. Any other broken test is listed in the PR with its intent kept.

**D10 Evidence.** New fixture module `src/testing/readSizeFixture.ts` (not grown into the 350-line
`contextBudgetFixture.ts`): 40 sources, 70 pipelines, 200-row dataset, per-entity fidelity tuned so base sizes land
within +-25% of the ticket's (87K/57K/63K/178K) or the gap is explained. Tests drive the registered tools through the
in-memory MCP client (`src/testing/serverSurface.js` pattern) over a stubbed HTTP layer.

## Risks / Trade-offs

- Agents that read `list_pipelines` as an array break: stated in the PR; descriptions show the envelope.
- Smaller defaults mean more calls; lean mode and the `next` args keep each call cheap.
- Pages are offset-based over live data: a write between calls can shift entries. Accepted (same as today's paging).
- Fetch cost of the context is unchanged (HEL-979 remains the place to fix it).

## Planner Notes

- Self-approved: cap value, default page sizes, shape change of `list_pipelines`, modifying HEL-865's
  "never breadth"/"verbose unchanged" requirements to allow marked paging. All are within the ticket's fix direction;
  no backend change, no new dependency.
- Red-first (C12) puts the fixture and failing size tests before implementation despite the "tests last" layout rule.

## Executor Notes (design gate round 2 non-blocking notes, adopted)

- `get_dataset_rows`' `page` carries `cursor` (the request cursor, absent on the first page) instead of `offset`.
- Top-level `limit` echoes the REQUESTED/effective default limit (today's meaning); `page.returned` is the count.
- `list_pipelines` `limit` max is 500 like its siblings.
- `WORKSPACE_CONTEXT_DEFAULT_BUDGET_BYTES` unparseable or <= 0 falls back to the read cap.
- Lean `list_data_sources` entries omit `pagingWarning`; the description says so. Keep the `pagingWarning` and
  inferredSchema-note phrases the existing tests require (`pagingRelay.test.ts:341`, `inferredSchemaNote.test.ts`).
- Calibrated defaults (executor, measured on the fixture): `list_data_sources` 7, `list_pipelines` 12 (D4/D5's
  10/20 were starting points); `oversizedEntity` is top-level on lists/rows and `truncation.page.oversizedEntity`
  on the context.
- `read.test.ts:39-68` (rows pass-through, `nextCursor` absent not null) are converted per D10b and listed in the PR.
