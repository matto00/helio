## Why

On a real workspace (39 sources, 69 pipelines) four helio-mcp read tools return 57-178K characters with default
arguments. Claude Code cuts an MCP result at 25,000 tokens and saves large results to a file, so agents end up parsing
saved files or working from partial reads. HEL-865 (concise mode) and HEL-377 (budget report) measure size but never
bound it. See `.concertino/runs/HEL-1765/evidence/premise-validation.md`.

## What Changes

- One response cap for the bounded read tools (design.md D1), enforced by construction: a page that would exceed it
  is shortened to whole entities, never cut mid-JSON.
- `list_data_sources`: smaller default `limit`, a `lean` mode, a `nextOffset` + truncation marker.
- `list_pipelines`: new client-side `limit`/`offset`, a `lean` mode, a paged envelope instead of a bare array
  (**shape change**, stated in the PR).
- `get_dataset_rows`: smaller default `limit`; a cap-shortened page returns a `nextCursor` that resumes exactly after
  the last row it returned.
- `get_workspace_context` and its resource: data sources and pipelines are paged under the cap, with a page marker in
  `truncation` and offset parameters to fetch the rest. Concise mode omits no more structure than today.
- Descriptions point at limit/offset/cursor/tag/lean and state the defaults, within the 4096-char cap.
- **BREAKING (agent-visible defaults):** default page sizes shrink and `list_pipelines` changes shape.

## Capabilities

### New Capabilities
- `mcp-read-response-bounds`: the response cap, default page sizes, lean modes and in-response truncation markers for
  helio-mcp's list, row and workspace-context reads.

### Modified Capabilities
- `mcp-concise-response-modes`: "never breadth" and "verbose default unchanged" now allow cap-driven paging of
  sources/pipelines across responses, always marked, never silent.

## Non-goals

- Backend pagination of `GET /api/pipelines` or the workspace context fan-out cost (HEL-979).
- Dropping step configs or other structure from concise context (separate HEL-1766 follow-up ticket).
- Other read tools (`list_dashboards`, `get_pipeline`, `analyze_pipeline`, output rows).
- Deploying helio-mcp (owner).

## Impact

helio-mcp only: `src/tools/read.ts` (split), `src/contextBudget.ts`, `src/contextBuild.ts`, `src/server.ts`
resource, golden files, tests, README, and `scripts/verifySupport.ts` (reads the `list_pipelines` envelope). No backend, schema or frontend change.
