## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed HEAD `aa05383c4e199e9897f770e60bce6a84a6a831d1` (the change dir is untracked). Spawn-cwd guard result: `READY ambient=/home/matt/Development/helio branch=feature/bound-mcp-read-sizes/HEL-1765`.

I judged the current artifacts (ticket.md, proposal.md, design.md, tasks.md, both spec deltas) against the live tree. I read the round-1 report as claims only.

### What I verified (with evidence)

- **Round-1 CR1 (when the cap may be exceeded): resolved.** The spec ("Bounded reads never exceed the response cap") now names two flagged cases and says they are the only ones:
  - a single oversized entity;
  - non-paged sections over the cap, flagged by `structuralFloorExceedsBudget: true`.

  D2 and D7 say the same. The spec also lists the non-paged sections. They match `WorkspaceContext`: `generatedAt`, `counts`, `dashboards`, `pipelineShapes`, `agentContext`, `connectors` and `outputsError` (`contextBuild.ts:295-319`), and D7 adds "and any other top-level section".
- **CR2 (measurement unit and env override): resolved.**
  - D7 fits on `JSON.stringify(context, null, 2).length` with `truncation` included, then re-measures. That is exactly the text the tool emits (`read.ts` `jsonResult`) and the text the resource emits (`server.ts:102`, verified).
  - D7 does not fit on today's compact `coreSize` (`contextBudget.ts`, which excludes `truncation`, verified).
  - D1 and the spec define the context's effective limit: the env value when set, otherwise the read cap. AC2 is coherent with that definition.
- **CR3 (paging past 200 sources): resolved.** Totals and `next` are computed over the assembled set. The overflow stays in `paginationTruncatedResources`, and a pointer gives `list_data_sources` with `offset: 200`. A spec scenario and the task 1.5 ">200-sources-no-loop" test cover it. `contextBuild.ts:171` calls `api.listDataSources()` with the default limit of 200, verified.
- **CR4 (`list_pipelines` shape consumer): resolved.**
  - `scripts/verifySupport.ts:96-101` does parse a bare array and loops over it with `for…of`, verified. D10a and task 2.9 update it, and the proposal Impact section names it.
  - `scripts/verify.ts:193-215` reads only `pipelineShapes`, a non-paged section, verified unaffected.
  - grep finds no other caller of `list_pipelines` in `src/` or `scripts/` outside tests.
- **CR5 (test conversion): resolved.** D10b and task 3.1 name every test I checked, and each claim holds:
  - `context.realistic.test.ts:291-345`: `toHaveLength`, the `full.pipelines[i]` loop, `< DEFAULT_BUDGET_BYTES` and `> 150_000`, all confirmed.
  - `context.test.ts:183-199`: the `structuralFloorExceedsBudget` "without dropping any resource" test, confirmed.
  - `contextRequestBudget.test.ts:131-160`: the byte-identical goldens, confirmed.
  - D10b gives a conversion rule that keeps each test's intent.
- **Row-cursor semantics (D6).**
  - `DataSourceRepository.scala:1045-1055` filters `seq > c`, and `nextCursor = page.lastOption.map(_.seq)` only when `hasMore`.
  - `RowResponseRow.seq: number` exists (`apiTypes/sources.ts:181`).
  - So a cap-shortened `nextCursor` set to the last returned row's seq resumes exactly at the first dropped row. That is correct.
- **Internal callers are unaffected (D4/C3).**
  - `HelioApi.listDataSources(limit = 200, …)` (`helioApi/sources.ts:30`) stays as it is.
  - `listSourceObjects` and the context fan-out call it directly.
  - The new default of 10 is tool-level only.
- **Lean fields exist.** `PipelineSummaryResponse.lastRunStatus` and `tag` exist (`apiTypes/pipelines.ts:75,81`). The source `type` and `tag` exist (`context.ts:148-152` and the list type).
- **File sizes and split (D9).**
  - Current line counts: `read.ts` 372, `contextBuild.ts` 327, `contextBudget.ts` 102, `server.ts` 110, `verifySupport.ts` 181, `contextBudgetFixture.ts` 350.
  - D9 moves three tools out of `read.ts` and puts the fixture in a new file. Neither is at risk of passing ~400 lines.
- **Descriptions (D8).**
  - `get_workspace_context` has about 835 characters of headroom (3261 now; the round-1 measurement fits the text I read).
  - D8 replaces the false "~25 sources / ~43 pipelines" sentence (`read.ts:358-359`) instead of appending.
  - D8 names the resource as the fifth description (`server.ts:86-92`).
- **Driver rulings.**
  - Concise mode omits exactly what it omits today (D7, plus the spec's "no more per-entity structure").
  - HEL-1766 is a non-goal.
  - There is no backend change.
  - Every default change is stated in the PR (proposal BREAKING note, AC6).
  - The truncation marker is in the response itself (D3/D7 and the spec).

  All respected.
- **Spec vs design coherence.**
  - The modified HEL-865 requirements allow paging only when it is marked.
  - "Concise first page returns more pipelines than full" can be satisfied because sources fill first. The existing realistic fixture's concise size is over 150K, so full sources with `inferredSchema` crowd pipelines off page one, and concise sources are counts only.
  - The completeness scenario follows `next` until it is absent. D7 guarantees `next` never points past the assembled set, so paging terminates.
- **Testability.**
  - The in-memory client harness exists (`src/testing/serverSurface.ts`).
  - Red-first comes before implementation (tasks 1.1-1.6).
  - Mutation proofs are listed (3.2).
  - Every AC maps to a task: AC1 to 1.2; AC2 to 1.3; AC3 to 1.4/1.5; AC4 to 2.3/2.4; AC5 to 2.8/1.5; AC6 to the PR; AC7 to D9/C3.

### Verdict: CONFIRM

All five round-1 change requests are fixed in the artifacts, and every file, line and semantic claim I checked holds against the tree. The remaining items below are small and an executor can resolve them without risk.

### Non-blocking notes

- **`read.test.ts` tests not named in D10b or task 3.1.** `read.test.ts:39-56` asserts `get_dataset_rows` returns `{rows, nextCursor, total}` verbatim with `toEqual`. That assertion breaks once a `page` object is added. Its sibling `:59-68` (`nextCursor` absent on the last page) must keep holding. Per D10b's catch-all, list both in the PR with their intent kept: pass-through of the server cursor, and absent rather than `null`.
- **Description tests not named in D8.** `pagingRelay.test.ts:341` requires both `list_data_sources` and `get_workspace_context` to keep naming `pagingWarning`. `inferredSchemaNote.test.ts` covers the inferredSchema note. D8's "existing description tests stay green unchanged" covers them, but keep both phrases when rewriting the descriptions.
- **Lean mode drops `pagingWarning`.** Lean `list_data_sources` drops `pagingWarning`. That is acceptable because lean is opt-in, but the description could say a lean entry omits it.
- **D3 `page.offset` for rows.** D3's `page.offset` has no meaning for `get_dataset_rows`, which is cursor-paged. Pick either the request `cursor` or omit the field, and document the choice.
- **D3 "`limit` echoes the effective page size".** This could mean the requested limit or the count returned. Echoing the requested limit (as today) keeps the existing field meaning, and `page.returned` carries the count.
- **`list_pipelines` has no stated `limit` maximum.** D5 adds `limit` without a maximum. Mirror the other tools' `.max(500)` for consistency.
- **`WORKSPACE_CONTEXT_DEFAULT_BUDGET_BYTES` edge values.** Today an unparseable value falls back to 200,000, and a value of 0 or below is accepted. Under D1 the fallback should be the read cap. A non-positive value should probably also fall back to the cap, as `HELIO_MCP_READ_RESPONSE_CAP_CHARS` requires a positive integer.
- **25,000 vs the file-save threshold.** 25,000 is still not proven to be under Claude Code's unknown file-save threshold. Record the after-sizes, and state the env override in the PR.
- **Design numbering.** Design labels run D10a, D10b, then D10. This is cosmetic only.
