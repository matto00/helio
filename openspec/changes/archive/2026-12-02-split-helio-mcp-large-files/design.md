## Context

Base 933101537. `git ls-files 'helio-mcp/*.ts' | xargs wc -l`, files over 400 lines:

| File | Lines | Kind |
| --- | --- | --- |
| `src/helioApi.ts` | 1665 | class `HelioApi` (88 methods) + wire interfaces |
| `src/types.ts` | 1553 | type-only (interfaces/type aliases, no value export) |
| `src/tools/write.ts` | 1189 | `registerWriteTools`: 32 sequential `server.registerTool` calls |
| `src/context.test.ts` | 989 | test |
| `src/context.ts` | 804 | workspace-context builder + budget |
| `src/tools/pipelinesHandlers.test.ts` | 654 | test |
| `src/tools/outputsHandlers.test.ts` | 509 | test |
| `src/server.test.ts` | 468 | test |
| `src/contextBudgetFixture.ts` | 464 | test fixture (non-`.test.ts`) |
| `scripts/verify.ts` | 451 | live verify script |
| `src/tools/outputs.ts` | 446 | `registerOutputTools` + six exported `*_DOC` strings |
| `src/helioApi.test.ts` | 431 | test |
| `src/httpClient.test.ts` | 425 | test |
| `src/oauth/provider.ts` | 419 | `HelioOAuthProvider` + seal types/constants |
| `src/tools/insightSurface.test.ts` | 411 | test |
| `src/tools/scheduleTools.test.ts` | 408 | test |

Guards that pin files by NAME (found at premise validation; the split is shaped around them, none is edited):
- `backend/.../CredentialSurfaceEnumerationSpec.scala`: the set of files under `helio-mcp/src` whose text contains
  "credential" (case-insensitive) must EQUAL a 19-path allow-list, which includes `types.ts`, `helioApi.ts`,
  `context.ts`, `tools/write.ts`, `server.test.ts`. So every line containing the token stays in its current file,
  and every allow-listed file keeps at least one; no new file may contain it (in code, comments or test names).
  Token lines today: `types.ts` 1027-1050 (connector types), `helioApi.ts` 437-493 and 726 (connector methods and
  `createRestDataSource`'s doc), `context.ts` 564 (inside `interface WorkspaceContext`), `write.ts` 280-309 (the two
  connector tool registrations), plus `server.test.ts`'s connector-parameter cases.
- `scripts/check-node-root-encoding.ts.mjs`: `KNOWN_EXEMPTIONS` keyed on file `helio-mcp/src/context.ts` + scope
  `buildOutputSummariesByPipeline`. That function stays in `context.ts`.
- `src/requestPathGuard.test.ts`: scans every non-test `.ts` under `src/` except `testing/`, `__golden__/` and the
  file named `contextBudgetFixture.ts`; every `/api/` template must interpolate only `pathSegment(...)`; floor 63
  sites; `fetch(` only in `httpClient.ts`, `oauth/familyClient.ts`, `oauth/patCheck.ts`.
- `scripts/verifyPayloads.test.ts`: reads `scripts/verify.ts` by name; every non-read `name: "..."` literal and every
  `VERIFY_WRITE_BUILDERS` call must be in that file.
- `src/server.scope.test.ts`: scans source files for the handler-registration form (file-agnostic).
- `src/tools/chartTypeDescriptions.test.ts:47` reads `tools/write.ts` by name and slices the `update_panel_appearance`
  registration (write.ts:751-779). (Added at design round 1.)
- `src/tools/csvDataSourceSchema.test.ts:44` reads `tools/write.ts` by name and slices the `create_csv_data_source`
  registration and its inputSchema (write.ts:239-272). (Added at design round 1.)

A repo-wide search for name-based reads (`readFileSync`/`readdirSync`/`resolve(__dirname, "<file>")`/
`join(__dirname, "<file>")` over `helio-mcp/src`, `helio-mcp/scripts`, `helio-mcp/e2e`, plus the root `scripts/` and
backend specs that name `helio-mcp/src/...`) is re-run by the executor before each file's split (tasks 2.0); any new
hit pins its block exactly like the ones above.

Only `httpApp.timeout.test.ts` uses `jest.mock` (on `./httpClient.js`, not split here).

## Goals / Non-Goals

**Goals:** every tracked `helio-mcp/` `.ts` file <= 400 lines at head (new modules aim for CONTRIBUTING.md:24's ~250);
behaviour byte-identical; tool/resource/prompt surface byte-identical in content AND order; test total and the
multiset of full test names identical; golden files untouched. **Non-Goals:** see proposal.md.

## Decisions

**D1. Facade rule: each split production file keeps its path and its exact exported-name set.** Moved symbols are
re-exported from the original file (`export { X } from` / `export type { X } from` / `export * from`). No import
site outside the split set is rewritten, so module identity, `instanceof` and any `jest.mock` path are unchanged.
Before/after exported-name sets of each original file are compared mechanically (D9) and must be equal. A new
module never VALUE-imports its own facade (no ESM cycle); `import type` from the facade is allowed (erased).

**D2. Code moves verbatim.** Bodies, string literals, doc comments and statement order move unchanged; the only
permitted edits are import/export lines, a one-paragraph header naming the module's contents and "split from
`<file>` (HEL-1945)", `private` -> `protected` (D4) and wrapping a contiguous run of `registerTool` calls in a
function (D5), wrapping `runChecks`'s read-only block in one function (D7), adding `export` to
`buildOutputSummariesByPipeline` (D6), and wrapping a too-large `describe`'s tests in an identically titled outer
`describe` in a second file (D8). No renames, no reformatting beyond what Prettier forces.

**D3. `types.ts` -> `src/apiTypes/*.ts` + facade.** (Directory deliberately not named `types/`, so `./types.js`
can never resolve ambiguously to a directory.) Groups by wire area, each a contiguous-or-cohesive set of interfaces:
`dashboards.ts` (Paged, ResourceMeta, dashboard/layout/snapshot), `sources.ts` (data sources, inferred schema,
paging, RestPagination, previews, CreateSourceResult), `outputs.ts` (output, capabilities, history, provenance,
preview), `pipelines.ts` (summary, roots, schedule, steps, runs, context details/analyze, cost, analyze),
`panels.ts` (panel requests/responses, controls, dashboard proposal panels), `proposals.ts` (pipeline/combined
proposals, shapes, teardown) — the executor may split further or regroup if a file would exceed 400, or fold a tiny group into a neighbour.
`types.ts` keeps the connector block (lines ~1000-1062: ConnectorFieldDescriptorResponse ... CreateConnectorResult,
every "credential" line) and `export * from "./apiTypes/<x>.js"` lines. Cross-module type references use
`import type`. A duplicate name across modules is a tsc error, so collisions cannot pass silently.

**D4. `helioApi.ts` -> a segment-class chain in `src/helioApi/` + facade.**
`helioApi/base.ts`: only `export class HelioApiBase { constructor(protected readonly http: HelioHttpClient) {} }`.
**Call rule:** a segment's methods may call `this.<m>` only for methods defined in that segment or an ancestor
(tsc enforces it). The nine intra-class call sites at base fix the placement: `getDashboard` -> `listDashboards`,
`listAllPanels`; `listSourceObjects` -> `listDataSources`; `runPipeline` -> `stepCountFields`, `pagingStopFields`;
`pagingStopFields` -> `getPipelineRunRecord`; `stepCountFields` -> `listPipelineSteps`; `updateDashboardLayout`/
`autoLayoutDashboard` -> `withLayoutConflict`. Each private helper lives in the segment of its caller(s) (made
`protected` only if a descendant calls it; otherwise it stays `private`): `listAllPanels` with `getDashboard`
(and `listDashboards` there or in an ancestor); `pagingStopFields`/`stepCountFields` with `runPipeline`, whose
segment must be or descend from the one holding `getPipelineRunRecord` and `listPipelineSteps`; `withLayoutConflict`
with the layout methods. The executor records the resulting segment order and each segment's method list in
`evidence/helioapi-segments.txt`. Domain segments each `extends` the previous one and hold methods verbatim, e.g.
`dashboards.ts`, `sources.ts` (data sources, datasets, csv/sql create), `pipelines.ts` (pipelines, roots, steps,
runs, shapes, schedules), `outputs.ts` (outputs, insight, ask, previews, capabilities), `proposals.ts`
(validate/apply proposal, patch sets, teardown), `mutations.ts` (update/delete/layout) — grouping is the executor's
within <= 400 lines each. `helioApi.ts` keeps: header doc, `export class HelioApi extends <last segment>` holding
the methods that carry the "credential" token (`listConnectors`, `listConnectorInstances`, `createConnector`,
`createPendingConnector`, `createRestDataSource`), and re-exports of the exported interfaces (`StaticColumn`,
`TruncatedRead`, `RunOutcome`, `DashboardWithPanels`, `ImageUploadOutcome`, `PipelineWithSteps`, `SourceObjects`),
which move to `helioApi/types.ts`. Module-private constants/functions (`CSV_LIKE_TYPES`, `DEFAULT_CHART_APPEARANCE`,
`withCompleteChartAppearance`) move to the one module that uses them, or to `helioApi/shared.ts` if two do — one
definition each. Overloads (`analyzePipeline`) stay together. `private` -> `protected` is compile-time only (no
runtime emit difference). Runtime difference accepted and stated: methods live on ancestor prototypes rather than
on `HelioApi.prototype` itself; nothing in helio-mcp reflects over `HelioApi.prototype` (grep `prototype`: only
`connectorSchema` prose) and `jest.spyOn` resolves inherited methods.
Rejected: (a) thin delegating methods on `HelioApi` calling free functions — rewrites every body (`this.http` ->
parameter) and keeps ~90 delegate stubs plus their doc comments, likely still > 400; (b) declaration merging +
`Object.assign(HelioApi.prototype, ...)` — loses type checking of `this` and is order-sensitive at load.

**D5. `tools/write.ts` -> contiguous-run registrars + facade.** `registerWriteTools(server, api)` stays in `write.ts`
and runs the original 32 registrations in original order (the SDK lists tools in registration order; D9.1's ordered
dump enforces it). Three registration blocks stay INLINE in `write.ts`, verbatim:
- original 239-353: `create_csv_data_source` (pinned by `csvDataSourceSchema.test.ts`) plus the two connector tools
  (every "credential" line) — one contiguous block;
- original 751-779: `update_panel_appearance` (pinned by `chartTypeDescriptions.test.ts`).
The runs between them move to sub-registrars, each `(server: McpServer, api: HelioApi): void` registering a
contiguous run, called from `registerWriteTools` at the run's original position:
- 68-238 (6 tools, ~171 lines) -> `tools/writeDashboards.ts` (name per content; executor may rename);
- 354-623 (`354` tool + the single 232-line registration at 391-623) -> one module, or two if > 400;
- 624-750 -> one module;
- 780-1189 (~410 lines) -> two modules split at a registration boundary (e.g. 780-1015 / 1016-1189).
The module-private `jsonResult`/`guarded` move to `tools/writeResult.ts` and are imported by `write.ts` and every
write sub-module; they are NOT merged with same-named helpers in other tool modules. Estimated `write.ts` at head:
~48 (header/imports) + 115 + 29 + ~15 (function frame and calls) ≈ 210 lines. Each new module's count is measured,
not assumed.

**D6. `context.ts` -> `contextBudget.ts`, `contextAgent.ts`, `contextPipelineDetails.ts`, `contextBuild.ts` + facade,
with one function-only import cycle.** Measured at base: keeping the `WorkspaceContext` interface (441-576, 136 lines,
holds the line-564 token), `buildOutputSummariesByPipeline` (220-257, 38 lines, pinned by KNOWN_EXEMPTIONS) and
`buildWorkspaceContext` (597-804 incl. its doc, ~208 lines, calls `buildOutputSummariesByPipeline`) plus header/imports
(1-54) is ~436 lines before any re-export line: over 400. So `buildWorkspaceContext` and `panelCount` (577-603) move to
`contextBuild.ts`, which value-imports `buildOutputSummariesByPipeline` (and any other `context.ts` value it uses)
from `./context.js`, while `context.ts` re-exports `buildWorkspaceContext` from `./contextBuild.js`: a cycle.
Chosen over (a) moving `buildOutputSummariesByPipeline` too and editing `scripts/check-node-root-encoding.ts.mjs`'s
KNOWN_EXEMPTIONS `file` key (a guard-data edit outside helio-mcp, out of this ticket's scope) and over editing
`WorkspaceContext` (not verbatim; the node-root-encoding guard reads interface bodies).
Why the cycle is load-safe: `contextBuild.ts` uses imported `context.ts` bindings only inside function bodies (none
at module top level; its default parameter `DEFAULT_BUDGET_BYTES` comes from `contextBudget.ts` and is evaluated at
call time); `buildOutputSummariesByPipeline` is a hoisted function declaration, initialised at module instantiation
in ESM, and TypeScript's CJS emit reads it through the live `context_1.` namespace at call time. Proof (D9.7): the
full jest suite (every `buildWorkspaceContext` test) green, plus the built ESM output (`npm --prefix helio-mcp run
build`, worktree-local gitignored `dist/`) imported in BOTH orders (`contextBuild.js` first, `context.js` first) in a
fresh `node` process, each calling `buildWorkspaceContext` against a minimal stub api and printing its top-level keys.
Exception to D1, stated: `context.ts`'s exported-name set GROWS by exactly `buildOutputSummariesByPipeline` (needed
for the import; no tool, resource or importer change). Every other export is unchanged.
Remaining moves: budget (`WorkspaceContextTruncation`, `readDefaultBudgetBytes`, `DEFAULT_BUDGET_BYTES`,
`PLACEHOLDER_TRUNCATION`, `CONCISE_OMITTED_DETAIL_KINDS`, `paginationTruncatedResources`, `coreSize`, `applyBudget`)
-> `contextBudget.ts`; agent context (`AGENT_MEMORY_TOP_N`, `AGENT_PREFERENCES_EMPTY`, `rankMemoryEntries`,
`buildAgentContext`) -> `contextAgent.ts`; pipeline details/analyze fetch + fallbacks + `mapAnalyzedSteps`
(+ `ZERO_ASSERTION_SUMMARY`, `flattenRowCount` if only used there) -> `contextPipelineDetails.ts`. `buildConnectors`,
`fetchAllOutputs`, `fetchPlacements`, `WorkspaceContextOutputSummary` may stay or move with their sole caller. Those
three modules never value-import `context.ts`. `DEFAULT_BUDGET_BYTES` is computed once at module load from the
environment; it moves once and is re-exported (still evaluated on first import of the facade).
Estimated `context.ts` at head: 54 + 38 + 136 + `MAX_IN_FLIGHT` + re-export lines ≈ 250-300; `contextBuild.ts` ≈ 250.

**D7. Small production files.** `tools/outputs.ts`: the six exported `*_DOC` constants -> `tools/outputsDocs.ts`,
re-exported. `oauth/provider.ts`: limits, seal interfaces, `REVOKED_MESSAGE`, `newJti`, `comparableResource` ->
`oauth/providerSeals.ts` (exported ones re-exported; module-private ones exported from the new module only).
`contextBudgetFixture.ts`: the step/history/failure builders and types/constants above `createFixture` ->
`contextBudgetFixtureData.ts`, EXCEPT any `/api/` template literal (that file is not name-excluded from
`requestPathGuard`); `createFixture` and `stripGeneratedAt` stay. `tools/outputs.ts`'s `*_DOC` constants are checked first for references to
anything that stays in `outputs.ts` (none may exist, so `outputsDocs.ts` never value-imports its facade).
`scripts/verify.ts`: helpers (`ToolCallResult`, `callToolRetrying`, `section`, `hasContent`, `textOf`, `parse`,
`isErrorOf`, original 38-76) -> `scripts/verifySupport.ts`. That alone leaves ~412 lines, and `verifyOutputHistory`
(385-447) cannot move (it holds the only `buildAddMetricOutputCall(`, `buildRunPipelineCall(` and
`buildGetOutputHistoryCall(` calls, which `verifyPayloads.test.ts` requires in `verify.ts`). So `runChecks`'s
read-only opening block, original lines 118-246 (`tools/list` through `get_dashboard`), moves verbatim into
`export async function runReadChecks(client: Client): Promise<void>` in `scripts/verifySupport.ts`, and `runChecks`
calls `await runReadChecks(client);` in its place. Checked at base: the block's locals (`tools`, `resources`,
`connectors`, `sources`, `outputs`, `pipelines`, `firstPipeline`, `firstOutput`, `firstSource`, `dashboards`,
`firstDashboard`) are not read after line 246 (the only textual match in 247-380 is inside a string); its `name:`
literals are all read tools (`list_*`, `get_*`, `analyze_*`); it holds no `build*(` call. The executor re-checks all
three before moving and records them in `evidence/verify-extraction.txt`. Estimated `verify.ts` at head ≈ 290.

**D8. Test splits.** Each over-limit test file splits along top-level `describe` blocks into siblings named
`<base>.<topic>.test.ts` (the repo's existing convention, e.g. `httpClient.bodyRead.test.ts`); the original name
keeps at least one block. Each piece carries verbatim copies of the imports and module-level setup it uses. A helper
used by more than one piece and longer than ~15 lines moves to `src/testing/<name>.ts` (excluded from the build and
from `requestPathGuard`); shorter ones may be copied. `server.test.ts` keeps every case containing "credential".
A single top-level `describe` too large for one file (context.test.ts's `buildWorkspaceContext — pipelines carry
Outputs...` at 145-526, 382 lines) splits its `it`s across two files, each wrapping them in an outer `describe` with
the IDENTICAL title and carrying that describe's scoped fixtures/hooks (146-207) verbatim, so every full test name
(and the D9.2 multiset) is unchanged and hooks run identically per test. No test body, title or assertion changes;
no test is added or removed.

**D9. Evidence (the refactor reading of C12), committed as `.txt` under this change's `evidence/`.**
1. Surface: `scripts/dumpToolSurface.ts` connects an in-memory client to `createServer(stubApi)` and prints
   `tools/list`, `resources/list`, `resources/templates/list`, `prompts/list` results as stable JSON (order as
   returned). Run before any source edit (base) and at head; `diff` must be empty. Red: mutate one tool
   description in a moved registrar, show a non-empty diff, revert.
2. Tests: before any edit, from the repo root, `nice -n 19 npx jest helio-mcp/ --maxWorkers=3 --json` -> per-file
   counts, total, and the sorted list of full names (`ancestorTitles` + `title`). Same at head. Totals equal,
   name multisets equal, zero failures.
3. Exports: for each split production file, the RESOLVED exported-name list (values and types, e.g. the TypeScript
   checker's `getExportsOfModule`, so `export *` is expanded) at base and head — equal.
4. Pinned mutations in MOVED code, each with a predicted killer in the unedited (or verbatim-split) suites, failing
   output kept, reverted: (a) `contextBudget.ts` `applyBudget` (predicted: `contextRequestBudget.test.ts` / golden
   comparison); (b) one `HelioApi` segment method's request path (predicted: the specific `helioApi*.test.ts` case the
   executor names before running; `requestPathGuard` checks only interpolation form and does not count); (c) one moved `write<Area>.ts` handler body (predicted: its handler test); (d) a field
   rename in one `apiTypes/*.ts` interface (predicted: `npm run check:helio-mcp-types` red). A mutation whose
   predicted killer stays green is a finding to report, never re-worded around.
5. Guards, each run explicitly and named in the evidence: `CredentialSurfaceEnumerationSpec` (sbt testOnly,
   -J-Xmx3g, nice), `node scripts/check-node-root-encoding.ts.mjs` and its selftest, `chartTypeDescriptions.test.ts`,
   `csvDataSourceSchema.test.ts`, `verifyPayloads.test.ts`, `requestPathGuard.test.ts`, `server.scope.test.ts`, and
   `grep -rliI credential helio-mcp/src | sort` equal to base.
6. Gates: `npm run check:helio-mcp-types`, root `npm run lint` (confirm it covers helio-mcp files), the pre-commit
   hook, `git diff <base> -- helio-mcp/src/__golden__` empty, and `git ls-files 'helio-mcp/*.ts' | xargs wc -l`
   with nothing > 400.
7. Cycle load-safety for D6 (built ESM imported in both orders, as described there) -> `evidence/context-cycle.txt`.

## Risks / Trade-offs

- [Tool order changes silently] -> contiguous-run rule (D5) + ordered dump diff (D9.1).
- [A guard goes blind rather than red] -> no new file may hold a "credential" token, an `/api/` template from the
  fixture, or a verify write call; D9.5 runs every name-pinned guard.
- [ESM cycle / load-order change] -> new modules never value-import their facade, except the one D6 cycle, which is
  function-only and proven in both load orders (D9.7); module-load side effects
  (`DEFAULT_BUDGET_BYTES`) still run on first import of the facade.
- [Duplicated module state] -> before moving, list module-level `let`/`Map`/`Set`/`WeakMap`/singletons in each
  split file; each keeps exactly one definition (recorded in evidence).
- [Bug found while splitting] -> follow-up triage escalation; code moves verbatim.

## Planner Notes

- Self-approved: adding `scripts/dumpToolSurface.ts` (tooling, reused by later waves); `src/apiTypes/` and
  `src/helioApi/` directories; `private` -> `protected` in `HelioApi` helpers.
- Linear search for open split tickets on these files could not be run from the orchestrator (no list tool); it is
  raised to the driver at Delivery.
