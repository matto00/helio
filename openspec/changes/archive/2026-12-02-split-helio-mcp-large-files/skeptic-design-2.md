## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD 933101537929b710b09cb8e26d2806fbf9439bfb. This is the base; there are no source edits yet, and the
change dir is untracked. I read ticket.md, driver-brief.md, proposal.md, design.md, tasks.md and .openspec.yaml. Every
claim below was re-derived from the tree. I did not take it from the round-1 report.

### What I verified (with evidence)

- **Inventory.** `git ls-files 'helio-mcp/*.ts' | xargs wc -l | awk '$1>400'` gives exactly the 16 files and counts in
  design.md's table (helioApi.ts 1665 ... scheduleTools.test.ts 408).
- **Guard walkers recurse, so new subdirectories stay in scope.**
  - requestPathGuard: `sourceFiles` recurses and excludes only `testing`, `__golden__` and the file name
    `contextBudgetFixture.ts`. So `helioApi/*.ts` and `contextBudgetFixtureData.ts` are still scanned, and the
    63-site floor is not lost.
  - check-node-root-encoding.ts.mjs: `listTsFiles(SRC_ROOT)` recurses and skips `*.test.ts`.
  - The KNOWN_EXEMPTIONS `scope` is the nearest preceding `function <name>`. Adding `export` to
    `buildOutputSummariesByPipeline` keeps it intact, because the function stays in context.ts.
- **D6 (round-1 CR1), context.ts.** Top-level map from grep:
  - Lines 1-54 are the header, imports and MAX_IN_FLIGHT.
  - Lines 142-257 are buildConnectors, fetchAllOutputs, fetchPlacements and buildOutputSummariesByPipeline (116 lines).
  - Lines 441-576 are `WorkspaceContext` (136 lines).
  - Retained size is about 54 + 116 + 136 + re-exports, roughly 315. It is lower still if the optional helpers move.
    Either way it is under 400.
  - contextBuild.ts would hold 577-804 (228 lines) plus imports, about 255.
  - `buildWorkspaceContext` uses these context.ts values: MAX_IN_FLIGHT, buildConnectors, fetchAllOutputs,
    fetchPlacements and buildOutputSummariesByPipeline. All are used only inside its body, never at module top
    level.
  - The budget functions use `WorkspaceContext` only as a type (`import type`, which is erased).
  - Root ESLint has no `import/no-cycle` rule (grep of eslint.config.cjs). The one function-only cycle is therefore
    lint-legal, and D9.7 proves it in both load orders.
  - jest runs ts-jest with NodeNext (jest.config.cjs). The real ESM path also runs through
    `rateLimitedContextProcess.test.ts`, which uses tsx. D9.7 covers the built ESM.
- **D5 (round-1 CR2), write.ts.** Registration starts are at
  68/112/139/161/184/204/239/273/294/354/391/624/663/689/720/751/780/831/877/895/912/925/937/956/968/1003/1016/1038/1050/1064/1092/1142.
  - That is 32 registrations, and all are unconditional.
  - The only function-scope locals are `layoutItemSchema`/`breakpointSchema` at 1083/1090. Their users are at 1092
    and 1142, all inside the proposed 1016-1188 run.
  - Module-private helpers are only `jsonResult`/`guarded` (49-65).
  - The pinned-test slices stay valid with 239-353 and 751-779 inline:
    - csvDataSourceSchema.test.ts:63 ends at the next `"register"`, which is the inline connector registration at 273.
    - chartTypeDescriptions.test.ts ends at the next `inputSchema`.
  - Estimated run sizes: 354-623 is 270, 624-750 is 127, 780-1015 is 236 and 1016-1188 is 173. Each is under 400
    with imports added.
- **D4 (round-1 CR3), HelioApi.**
  - The constructor is `constructor(private readonly http: HelioHttpClient)` (line 258).
  - There are exactly 9 non-`http` `this.` call sites (293, 303, 332, 936, 937, 952, 973, 1600, 1629). They match the
    design's call rule.
  - The private helpers are at 272, 946, 964 and 1644.
  - Nothing reflects over the prototype: grep for `prototype`, `spyOn(api`, `getOwnPropertyNames` and `["http"]`
    found no hit on HelioApi.
  - The credential methods sit at 436-524 and 722-760. The facade estimate of about 250 lines is plausible.
- **D7 (round-1 CR4), verify.ts.**
  - runChecks starts at 113. The block from 118 to 246 declares tools, resources, connectors, sources, outputs,
    pipelines, firstPipeline, firstOutput, firstSource, dashboards and firstDashboard.
  - None of those is read in 247-385. The single word match is inside a string at about line 264.
  - The block has no `return`, `break` or `continue`, no `process.exit` and no `build*(` call. It does not use
    `runId` or `ledger`.
  - verify.ts "runs `main()` on import" (rateLimitRetry.ts:8). The direction verify.ts imports verifySupport.ts is
    therefore the only safe one, and it is the direction the design uses.
- **D8 (round-1 CR5), tests.** Top-level describe extents are fine. The only describe over about 330 lines is
  context.test.ts 145-526 (382). D8's identical-title outer-describe technique covers it: preamble 67, plus fixtures
  146-207 (62), plus about 160 lines of `it`s per file, gives roughly 290 per file. Every other file splits along
  existing describes; for example server.test.ts has a 171-line preamble and describes of at most 109 lines.
- **Credential guard.** `grep -rliI credential helio-mcp/src | wc -l` gives 19. Among the split files, the only test
  token is server.test.ts:246. The copied test preambles (context, helioApi, server) carry no token. scripts/verify.ts:9
  has one, but it is outside `helio-mcp/src`, so the guard does not apply.
- **types.ts.** It is type-only: the only imports are two `import type` lines and there is no value export. The
  connector block is contiguous at about 1000-1062. `export *` name collisions are a tsc error (TS2308), so the
  design's collision claim holds.
- **Small files.**
  - outputs.ts `*_DOC` (58-148) contain no `${...}` interpolation, so there is no back-reference into the facade.
  - provider.ts sizes: 43-97 moves out, leaving about 365.
  - In contextBudgetFixture.ts, `createFixture` (190-458) holds the `/api/` template and stays. The result is about
    300 lines.
- **skip_specs.** `skip_specs: true` has archive precedent (for example 2026-08-26-ci-cve-security-gate). This is a
  structure-only change with no requirement delta, so that is correct.

### Verdict: CONFIRM

All five round-1 change requests are addressed with measured ranges, and I re-measured each one independently. I found
no placeholder, contradiction or uncovered AC that blocks implementation.

### Non-blocking notes

1. **verifyPayloads guard scope narrows.** Moving `runReadChecks` into `scripts/verifySupport.ts` puts tool calls in
   a file that verifyPayloads.test.ts does not read. It is clean at head, because only read names move. But a future
   write call added to verifySupport.ts would escape the "no hand-written write call" check. Raise a follow-up triage
   escalation to widen the guard. Do not edit it in this PR.
2. **CredentialSurfaceEnumerationSpec evidence.** The evidence must show the spec actually executed: a test count
   greater than 0 and the project path from this worktree, not just exit 0. The sbt 2 caching and HEL-1468
   lost-events traps are in MISTAKES.md. Use `nice -n 19 sbt -batch -Dsbt.server.autostart=false -J-Xmx3g "testOnly
   com.helio.services.assistant.CredentialSurfaceEnumerationSpec"` from the worktree's `backend/`.
3. **D2 wording.** D2's "only permitted edits" list names `export` only for `buildOutputSummariesByPipeline`. D7 and
   D6 also add `export` to module-private items that move into new modules: provider seals, `coreSize`,
   `PLACEHOLDER_TRUNCATION` and others used by contextBuild.ts. "Import/export lines" covers this on a fair reading.
   The executor should state it in evidence rather than treat it as a deviation.
4. **Overlapping ranges in D6.** D6 gives panelCount as "577-603" and buildWorkspaceContext as "597-804". At base,
   `buildWorkspaceContext`'s declaration is at 604, so the executor should use real ranges (C5 already requires this).
5. **Comment placement in D5.** D5's 751-779 inline range includes 774-779, the doc comment for `update_panel`
   (registered at 780). That comment says "update_panel_appearance above". Keep the comment with whichever side the
   executor picks, verbatim. Either way is behaviour-neutral, but evidence should name the choice.
6. **D4 notes.** `RawCreateSourceResponse` (helioApi.ts:108) is a module-private interface that D4's placement list
   does not name. Place it with its user. The design also avoids a `types/` directory but creates a `helioApi/`
   directory beside `helioApi.ts`. A wrong resolution there would fail loudly, because there is no `index.ts`, so
   this is cosmetic.
7. **AC 5 has no task line.** The AC says to fold in any open split ticket. Under the driver override it becomes a
   Delivery escalation, which the Planner Notes record. The orchestrator should carry it into the Delivery
   escalation so it is not dropped.
8. **Mutation (c) may survive.** For D9.4(c), the write handlers are exercised mostly through `createServer`-based
   tests. If the predicted killer stays green, that is a finding, as the design already says. It is not grounds to
   re-pick the mutation.
