## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 933101537929b710b09cb8e26d2806fbf9439bfb (base = HEAD; no source edits yet). Planning artifacts read:
ticket.md, proposal.md, design.md, tasks.md, driver-brief.md, workflow-state.md.

### What I verified (with evidence)

- **Line counts:** `git ls-files 'helio-mcp/*.ts' | xargs wc -l` gives exactly the 16 files in design.md's table, with the same
  counts (helioApi.ts 1665 ... scheduleTools.test.ts 408). Confirmed.
- **CredentialSurfaceEnumerationSpec:** the spec (lines 79-121) compares the set of case-insensitive "credential" files
  under `helio-mcp/src` with a 19-entry allow-list. `grep -rliI credential helio-mcp/src` returns exactly those 19
  files today. Token lines in the split set: types.ts 1027-1050, helioApi.ts 437-493 and 726, context.ts 564,
  write.ts 280-309, server.test.ts 246. These match design.md. The imports of write.ts carry no token. Confirmed.
- **requestPathGuard.test.ts:** it excludes `testing/`, `__golden__/` and the file name `contextBudgetFixture.ts`, has a
  63-site floor and a 3-file `fetch(` allow-list. In contextBudgetFixture.ts the only `` `/api/...${}` `` template is at
  line 434, inside `createFixture`, which D7 keeps. The other `/api/` mentions in the moved range (lines 29, 106) are
  comment code-spans that the TEMPLATE regex does not match. D7 is sound here.
- **check-node-root-encoding.ts.mjs:** has one KNOWN_EXEMPTIONS entry, keyed to file `helio-mcp/src/context.ts`, scope
  `buildOutputSummariesByPipeline`, count 1. A stale entry fails the guard. The type-level check is keyed on interface
  name, not file, so the apiTypes moves are safe. Confirmed.
- **verifyPayloads.test.ts:112-128:** reads `verify.ts` by name. It requires every non-read `name:` literal and every
  `${builder}(` call to be in that file.
- **server.scope.test.ts:** walks every non-test `.ts`, so it is file-agnostic. Safe.
- **createServer:** registration is unconditional (server.ts:62-76), so one dump covers the whole surface. The D9.1
  approach is sound.
- **Reflection over HelioApi:** grep finds no `HelioApi.prototype`, `getOwnPropertyNames`, `extends HelioApi` or
  `["http"]` access. The D4 runtime-difference claim holds.
- **I searched for every test or script that reads a split file by name**, using
  `grep -rn readFileSync|readdirSync` over helio-mcp/src, helio-mcp/scripts and helio-mcp/e2e, plus a string-literal
  search for `"write.ts"` and similar. The design lists none of the following:
  - `src/tools/chartTypeDescriptions.test.ts:47` reads `resolve(__dirname, "write.ts")` and slices the
    `"update_panel_appearance"` registration (write.ts:751-779). It asserts `start > -1` and description content.
  - `src/tools/csvDataSourceSchema.test.ts:44` reads `join(__dirname, "write.ts")` and slices the
    `"create_csv_data_source"` registration (write.ts:239-272), including its inputSchema text.
- **HelioApi intra-class calls:** `grep -noE "this\.[a-zA-Z]+" helioApi.ts` without `this.http` finds 9 sites:
  - 293 `listDashboards` and 303 `listAllPanels`, both in getDashboard
  - 332 `listDataSources`
  - 936-937 `stepCountFields` and `pagingStopFields`, both in runPipeline
  - 952 `this.getPipelineRunRecord`, in pagingStopFields
  - 973 `this.listPipelineSteps`, in stepCountFields
  - 1600 and 1629 `withLayoutConflict`
- **context.ts retained size under D6**, measured with `sed -n A,Bp | wc -l`:
  - Lines 1-54 (header doc, imports, MAX_IN_FLIGHT): 54
  - Lines 142-257 (buildConnectors, WorkspaceContextOutputSummary, fetchAllOutputs, fetchPlacements,
    buildOutputSummariesByPipeline): 116
  - Lines 441-804 (WorkspaceContext 136, panelCount 27, buildWorkspaceContext 201): 364
  - Total is about 534 lines, against a 400-line target.
- **verify.ts:** the helpers D7 moves (lines 38-76) are 39 lines, so verify.ts drops to about 412-415 after the new
  import. `verifyOutputHistory` (385-447) holds the only `buildAddMetricOutputCall(`, `buildRunPipelineCall(` and
  `buildGetOutputHistoryCall(` calls, so the verifyPayloads guard pins it to verify.ts.
- **Test top-level describes:** each over-limit test file has at least two, so a split along them is possible. The
  exception is context.test.ts: its describe at lines 145-526 is 382 lines on its own, before imports and the
  preamble helpers (lines 1-67).

### Verdict: REFUTE

### Change Requests

1. **D6 cannot meet the <=400 AC as constrained.**
   - About 534 lines stay in context.ts.
   - Even the smallest set allowed by D1 (no value cycle), D2 (verbatim) and C3 (no guard edit) is about 429 lines:
     the header and imports, the WorkspaceContext interface (it must stay because it holds the line-564 token), the
     pinned `buildOutputSummariesByPipeline`, and `buildWorkspaceContext` (201 lines, which value-calls
     `buildOutputSummariesByPipeline`).
   - The design must pick one of these options and state it, with a re-measured line count:
     - (a) Move `buildWorkspaceContext` with `buildOutputSummariesByPipeline` and its helpers into a new module, and
       update the `file` key of the KNOWN_EXEMPTIONS entry. This is a data edit to a guard: the design must say so,
       note that `check-node-root-encoding.ts.selftest.mjs` refers to `helio-mcp/src/context.ts` (line 56), and prove
       the guard still fails (stale or violation) under a mutation.
     - (b) Explicitly allow a function-only ESM cycle (`contextBuild.ts` value-imports `buildOutputSummariesByPipeline`
       from `context.ts`), with the reasoning for why load order is safe and a test that proves it.
     - (c) Another approach that is actually measured.
   - "Fewer than 400" must be shown from line ranges, not assumed.
2. **Two name-pinned guards on `tools/write.ts` are missing from design.md's guard list, D5 and C3.**
   - `chartTypeDescriptions.test.ts:47` pins the `update_panel_appearance` registration.
   - `csvDataSourceSchema.test.ts:44` pins the `create_csv_data_source` registration and its inputSchema.
   - D5's area grouping would move both, turning these tests red. The executor's only ways out would be to edit a
     test, which D8 and the Non-goals forbid, or to improvise.
   - Fix: state that write.ts keeps the `create_csv_data_source` registration (239-272) inline. It is contiguous with
     the connector block (273-353), so 239-353 stays together. write.ts also keeps the `update_panel_appearance`
     registration (751-779) inline, with sub-registrars covering the contiguous runs between them.
   - Add both tests to the guard list and to C3. Re-check write.ts's retained size, which should be roughly 48 lines
     of imports and header, plus 115, plus 29, plus the call frame.
3. **D4 places helpers in `HelioApiBase` that cannot compile there.**
   - `pagingStopFields` calls `this.getPipelineRunRecord` (helioApi.ts:952).
   - `stepCountFields` calls `this.listPipelineSteps` (helioApi.ts:973).
   - Both callees would live in a descendant segment, so `this` typed as `HelioApiBase` is a tsc error.
   - Fix: add the rule that a segment may call `this.` methods only of itself or an ancestor. Place each helper in the
     segment of its only caller: `listAllPanels` goes with getDashboard, `pagingStopFields` and `stepCountFields` go
     with runPipeline, `withLayoutConflict` goes with the layout methods. Alternatively, put it below its callees.
   - Record the segment order this call graph requires. Base then holds only the constructor and `http`.
4. **The D7 fallback for `scripts/verify.ts` is unspecified and conflicts with D2.**
   - Moving the helpers alone leaves about 412-415 lines.
   - `verifyOutputHistory` cannot move, because the verifyPayloads guard requires its three builder calls in
     verify.ts.
   - The only remaining option is to extract part of `runChecks`'s body. That is not one of D2's permitted edits, and
     "move only read-only blocks" can be read in two ways.
   - Fix: name the exact extraction and add it to D2's permitted edits. For example, wrap the contiguous read-only
     sections of `runChecks` (the `tools/list` through `get_dashboard` sections, about file lines 118-246) verbatim in
     one function in `verifySupport.ts` taking `client`, after confirming that no later section reads their locals
     (`sources`, `pipelines`, `dashboards`, `firstSource`, and so on).
   - Show that the extracted block contains no non-read `name:` literal and no `build*(` call.
5. **D8 has no rule for a single top-level describe that is itself near the limit.**
   - context.test.ts's `"buildWorkspaceContext — pipelines carry Outputs..."` describe (145-526) is 382 lines.
   - Any file containing it plus imports and helpers exceeds 400.
   - Fix: state the allowed technique. For example, split its `it`s across two files, each wrapping them in an
     identically titled outer describe and carrying the describe-scoped fixtures (lines 146-207) verbatim, so the full
     names, and therefore the D9.2 multiset, are unchanged.
   - Alternatively, name the preamble helpers that move to `src/testing/` and show the arithmetic.

### Non-blocking notes

- In D3, "the executor may merge/rename groups if a file would exceed 400" should read "split or regroup". Merging
  does not fix an over-limit file.
- In D9.4(b), `requestPathGuard` will not kill a changed path literal: it only checks the interpolation form. Name the
  specific `helioApi*.test.ts` case as the predicted killer.
- D9.5 should also run the D8/C3 pins above (`chartTypeDescriptions.test.ts`, `csvDataSourceSchema.test.ts`,
  `verifyPayloads.test.ts`, `requestPathGuard.test.ts`) and name them in the evidence, not leave them only to the full
  suite.
- For D7, the six `*_DOC` constants in tools/outputs.ts (58-148) should be checked for references to anything that
  stays in outputs.ts before the move, so the new module never value-imports its facade.
