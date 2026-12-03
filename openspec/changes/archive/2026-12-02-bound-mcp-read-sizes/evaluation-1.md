## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `7503a1e2ecf04998f9d4e9061b1941f81b9d1a8e` against live base `aa05383c4e199e9897f770e60bce6a84a6a831d1`
(commits 093bd3373, cf585405f, 7503a1e2e). Evaluator artifacts: `.concertino/runs/HEL-1765/evidence/evaluator-1/`.

### Phase 1: Spec Review — PASS
Issues: none blocking.
- AC1: I re-measured base sizes myself. I copied HEAD's four spec files and the 093bd3373 fixture onto a detached base
  checkout. Results: sources 103,076, pipelines 61,647, rows 71,704, context full 296,152, concise 202,744, resource
  296,152. These match `base-sizes.txt` exactly and are within +-25% of the ticket's numbers.
- AC2: I re-measured at HEAD with `measure.mts`. Results: sources 18,310, pipelines 11,434, rows 17,865, context full
  23,623, concise 23,254, resource 23,623. All are <= 25,000 and match `after-sizes.txt`. The cap holds by
  construction:
  - `fitToCap` and `contextPage.largest` only accept a count that was measured to fit.
  - The rendered text is always the real final text with markers included. The context re-measures to a fixed point
    for `estimatedSizeBytes`.
  - Rendered length is not strictly monotonic, because the note disappears on a full page. That can only make a page
    shorter than the best possible, never over the cap.
- AC3: the marker appears on every shortened response, and `next` holds the exact arguments.
  - Row `nextCursor` = seq of the last kept row. This is consistent with the server: `DataSourceRepository.listRows`
    also uses the last kept seq with `seq > cursor`.
  - Paging-completeness tests cover all four tools.
  - With more than 200 sources, paging stops at the assembled set and the note names `list_data_sources` with
    `offset: 200`. I mutation-verified this.
- AC4: lean mode and the paged envelope are present. AC5: the five touched descriptions are 1773 / 1071 / 907 / 3749
  / 601 chars. The existing description tests (inferredSchemaNote, pagingRelay, stepTypeDocs) are green and
  unchanged.
- AC6: the default changes are listed in `files-modified.md` for the PR body.
- AC7: no backend change. `helioApi.ts` is untouched, so `listSourceObjects` and the context fan-out keep 200.
- C5: the golden diff is confined to `truncation`. `realisticFixture.ts` is a verbatim move: diff = header, import
  paths, `export` keywords and `BIG_BUDGET`. The converted tests keep their intent per D10b.
- `scripts/verifySupport.ts` now reads `.items`. `scripts/verify.ts` reads `pipelineShapes` only, so it is unaffected.
- Orchestrator commit 7503a1e2e touches only design.md and the spec scenario. Both are consistent with the
  calibrated defaults of 7 / 12.

### Phase 2: Code Review — FAIL
Gates (my own fresh run, in WORKTREE_PATH, after `cd helio-mcp && nice -n 19 npm ci`):
- `npm run lint`: 0 warnings.
- `npm run format:check`: clean.
- helio-mcp `npm run typecheck`: covers src + scripts + e2e, clean.
- helio-mcp `npm run build`: ok.
- `npx jest --maxWorkers=3` (full root jest): 112 suites, 1130 tests, all pass.

Red evidence: genuine. On a base checkout, HEAD's spec files give 40 failed / 3 passed / 43. This reproduces
`red-output.txt` line for line. The failures are real assertion failures against base behavior (sizes 296,152 /
103,076 ..., missing `page`, wrong offsets). The one exception is `responseCap.test.ts`: its module does not exist at
base, which is expected. Because the counts and test names match, the specs were not weakened after the red run.
The known deviation (specs committed with the implementation because the hook runs full jest) is acceptable.
Nit: the 093bd3373 commit message says "39/43 failing", but the run shows 40/43.

Mutation proofs: I ran 16 mutations of my own (`mutations-eval*.txt`). Fourteen turn the suite red, including the
executor's four and these new ones:
- context next offset off by one
- `list_pipelines` total = slice length
- context budget back to 200,000
- lean ignored
- no minimum-one entity
- no beyond-fetch note
- rows default limit 200
- oversized flag dropped on lists

**Two mutations survive the full helio-mcp suite (1084/1084 green).** Both are spec'd behaviors with no test:
1. In `contextPage.ts`, the context `truncation.page.oversizedEntity` is never set (`oversized = false`). The spec
   requirement "One oversized entity is still returned and flagged" covers the context as well. No test exercises
   it, though my probe (`probe.mts`) shows the behavior itself is correct today (32,489 chars, 1 source,
   `oversizedEntity: true`).
2. `applied` ignores the page (`applied: omittedDetailKinds.length > 0`). The spec requirement "Omission is always
   detectable" says a response that returns only a page SHALL record applied. The only test that checks `applied`
   on a short page uses `concise: true`, where `applied` is already true because of the omitted detail. So the
   full-mode short-page case is unguarded. The behavior is correct today: a full first page and a later page both
   report `applied: true`.

Other checks:
- File budgets: no file over ~400 lines was created or grown. `read.ts` went from 372 to 311 lines. The new files are
  all <= 327 lines.
- No `any` without an eslint-disable justification (test files only). No dead code. Error handling goes through
  `guardedText` and `errorResult`.

### Phase 3: UI Review — N/A
No UI-trigger paths changed (helio-mcp only). No servers were started.

### Overall: FAIL

### Change Requests
1. `helio-mcp/src/readBounds.context.test.ts` (describe "context floors and the 200-source fetch"): add a test for
   a context whose first remaining source alone exceeds the cap. Use `buildReadSizeWorkspace({ oversizedSourceChars:
   30_000 })` and call `get_workspace_context` with `{}`. Assert:
   - `dataSources` has length 1
   - `truncation.page.oversizedEntity === true`
   - `truncation.structuralFloorExceedsBudget === false`
   - `truncation.page.next` equals `{dataSourceOffset: 1, pipelineOffset: 0}`

   The test must fail under the mutation `oversized = false;` at `contextPage.ts` (the
   `oversized = !floorExceeds && ...` line). Record that red in `mutation-proofs.txt`.
2. `helio-mcp/src/readBounds.context.test.ts`: add a FULL-mode (no `concise`) assertion that a short page reports
   `truncation.applied === true` with `omittedDetailKinds` `[]`. Do this for the first page of the 40/70 fixture,
   and also for a later page (non-zero offsets that return the rest). The test must fail under the mutation
   `applied: omittedDetailKinds.length > 0,` in `contextPage.ts`. Record that red in `mutation-proofs.txt`.
3. `helio-mcp/src/tools/read.ts` (get_workspace_context description, "never longer than 25,000 characters") and
   `helio-mcp/src/server.ts` (resource description, "at most 25,000 characters") hard-code the cap. `readLists.ts`
   derives it from `READ_RESPONSE_CAP_CHARS` (`CAP_TEXT`). Build both strings from the same constant, the context's
   effective `DEFAULT_BUDGET_BYTES` formatted with `toLocaleString("en-US")`. Then the advertised limit cannot
   contradict the env override, and the value has one source. `readBounds.size.test.ts` still passes, because the
   default renders "25,000".

### Non-blocking Suggestions
- Fix the "39/43" in the PR text: the red run is 40 failed / 3 passed / 43.
- `readBounds.size.test.ts` "a default page is a calibrated page" asserts `<= 10` / `<= 20`, but the defaults are
  7 / 12. Consider asserting exactly `DEFAULT_SOURCES_LIMIT` / `DEFAULT_PIPELINES_LIMIT` (both exported).
- `helio-mcp/README.md` grows 541 -> 564 lines. It is a doc, not a source file, so it is outside the source budget;
  noted only.
- A full-mode read of the 40/70 fixture takes 13 context calls. That is acceptable and documented ("pass concise:
  true"); it may be worth a line in the PR body.
