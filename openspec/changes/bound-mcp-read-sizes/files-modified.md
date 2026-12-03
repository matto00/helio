- `helio-mcp/src/responseCap.ts` — new: 25,000-char read cap (env HELIO_MCP_READ_RESPONSE_CAP_CHARS), `fitToCap`, list-page envelope + marker
- `helio-mcp/src/tools/toolResult.ts` — new: shared jsonResult/guarded/guardedText/errorResult (moved out of read.ts)
- `helio-mcp/src/tools/readLists.ts` — new: list_data_sources / list_pipelines / get_dataset_rows, now paged, capped, lean (split from read.ts)
- `helio-mcp/src/tools/read.ts` — registers the moved tools at their original positions; get_workspace_context gains dataSourceOffset/pipelineOffset and new description (372 -> 311 lines)
- `helio-mcp/src/contextPage.ts` — new: pages assembled context sources then pipelines under the emitted-text budget; `applyBudget` now lives here
- `helio-mcp/src/contextBudget.ts` — DEFAULT_BUDGET_BYTES defaults to the read cap; `truncation.page` type; old size-reporting applyBudget removed
- `helio-mcp/src/contextBuild.ts`, `helio-mcp/src/context.ts` — thread offsets, re-export
- `helio-mcp/src/server.ts` — resource description states it is the first page
- `helio-mcp/scripts/verifySupport.ts` — reads list_pipelines `.items`
- `helio-mcp/README.md` — "Bounded reads" section
- `helio-mcp/src/__golden__/workspaceContext.full.json` — regenerated (see next line)
- `helio-mcp/src/__golden__/workspaceContext.concise.json` — regenerated; diff confined to `truncation` (estimatedSizeBytes now emitted length; new `page`)
- `helio-mcp/src/testing/readSizeFixture.ts` — new 40/70/200 fixture + in-memory MCP call helpers
- `helio-mcp/src/testing/realisticFixture.ts` — new: 25/43 fixture moved verbatim out of context.realistic.test.ts (file budget)
- `helio-mcp/src/responseCap.test.ts`, `readBounds.size.test.ts`, `readBounds.paging.test.ts`, `readBounds.context.test.ts` — new specs (size budget, paging completeness, marker, lean, oversized, descriptions, context floors, >200 sources)
- `helio-mcp/src/context.realistic.test.ts` — converted per D10b (never-breadth via next offsets; large budget for detail comparisons)
- `helio-mcp/src/context.test.ts` — truncation fixture gains `page`; floor test added for the new non-paged-sections meaning
- `helio-mcp/src/pagingRelay.test.ts` — stale "verbatim pass-through" comment corrected (final-gate note)
- `helio-mcp/src/tools/read.test.ts` — rows pass-through converted (toMatchObject; limit and page now present)
- `openspec/changes/bound-mcp-read-sizes/red-output.txt` — red run at base; tasks.md ticked

DEFAULT CHANGES FOR THE PR BODY: list_data_sources default limit 200 -> 7 (new `lean`); list_pipelines now paged, default 12, new limit/offset/lean, SHAPE CHANGE bare array -> {items,total,offset,limit,page}; get_dataset_rows default limit 200 -> 50 and carries `limit` + `page`; get_workspace_context/resource first page only (sources fill first, full-mode first page may hold zero pipelines), context budget default 200,000 -> 25,000, new `truncation.page`, truncation.estimatedSizeBytes is now the emitted pretty-printed length; response cap 25,000 chars.

NOTES FOR THE PR BODY: the red run at base was 40 failed / 3 passed / 43 (commit 093bd3373's message says 39/43; red-output.txt was captured before one assertion was added; the committed specs fail 40 of 43). A full-mode read of the 40/70 fixture takes 13 context calls (pass concise: true for fewer). Cycle 2: tool and resource descriptions derive the cap from the effective context budget constant; added context oversized-entity and full-mode short-page `applied` tests (mutation reds in mutation-proofs.txt).

MEANING CHANGES FOR THE PR BODY: `truncation.applied` is now true when detail was omitted OR the page is short (sources or pipelines left, or a non-zero offset), where before it meant only omitted detail; `truncation.structuralFloorExceedsBudget` now means the always-returned non-paged sections alone exceed the budget (it used to mean the whole context did); `truncation.page.oversizedEntity` is new for a single source or pipeline over the budget.
