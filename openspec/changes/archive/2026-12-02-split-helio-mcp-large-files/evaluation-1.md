## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `ac7c6523ef556f592ef9bd072aa0af7b8c708a31` against the live-resolved base
`933101537929b710b09cb8e26d2806fbf9439bfb` (from `resolve-review-base.sh`). The worktree was clean.
I re-ran every gate myself. All scratch output is in
`/home/matt/Development/helio/.concertino/scratch/HEL-1945/eval-*`.

### Phase 1: Spec Review — PASS
Issues: none blocking.

- Scope: the diff touches only `helio-mcp/**` and `openspec/changes/split-helio-mcp-large-files/**`.
  There is no backend, frontend, schema or golden change: `git diff 933101537 HEAD -- helio-mcp/src/__golden__` is empty.
- AC "every helio-mcp .ts file at or under 400 lines": `git ls-files 'helio-mcp/*.ts' | xargs wc -l` has no file
  over 400. The largest is `src/context.realistic.test.ts` at 386 lines.
  Before and after counts are in `evidence/line-counts-{before,after}.txt` for the PR body.
- AC "no tool-surface change": I checked this independently. See Phase 2.
- AC "jest, typecheck and lint stay green": see Phase 2.
- AC "CredentialSurfaceEnumerationSpec passes, no new credential string": see Phase 2.
- AC "fold in open split tickets": per the driver override, this is raised to the driver at Delivery
  (design.md Planner Notes). It is not this run's job.
- Every task in tasks.md is ticked and matches the diff.
- The non-retired CONSTRAINTS C1-C5 are honoured:
  - The guards are not edited.
  - `create_csv_data_source`, the two connector tools and `update_panel_appearance` stay inline in `write.ts`.
  - `buildOutputSummariesByPipeline` stays in `context.ts`.
  - The fixture's `/api/` templates stay in `contextBudgetFixture.ts`. `contextBudgetFixtureData.ts` has `/api/` only in comments.
  - The verify write calls stay in `verify.ts`.
  - Base evidence was committed in `abf247096`. Its only helio-mcp change is the new `dumpToolSurface.ts`, so the base evidence was taken before any source edit.

### Phase 2: Code Review — PASS
Issues: none blocking. All gates below are my own fresh runs at HEAD.

**Gates**

- **Tool surface.**
  - I ran `scripts/dumpToolSurface.ts` at HEAD. The output is byte-identical (`cmp`) to `evidence/surface-base.json`: 79 tools, 1 resource, 0 templates, prompts unsupported.
  - I also did not trust the committed base file. I extracted the base sources with `git archive 933101537 helio-mcp/src` and dumped them with the same script. That dump is also byte-identical to HEAD.
  - Tool names, descriptions, schemas and registration order are therefore unchanged.
- **Jest.** I ran it from the repo root: `nice -n 19 npx jest helio-mcp/ --maxWorkers=3 --json`. Result: 101 suites, 1011 tests, all passed. Base was 90 suites and 1011 tests; the extra suites are the 11 new sibling files.
  - The sorted full test names (ancestorTitles + title) match `evidence/jest-base-names.txt` as a multiset.
  - The only textual difference is one multi-line `requestPathGuard` title: the evidence file stores it with literal `\n` escapes. It is the same test.
- **Typecheck.** `npm run check:helio-mcp-types` exits 0. Its tsconfig covers `src/`, `scripts/` and `e2e/`.
- **Lint.** `npx eslint helio-mcp --max-warnings=0` exits 0. I confirmed helio-mcp files are actually linted, not ignored, using the JSON formatter on `write.ts` and `helioApi/sources.ts`.
- **Format.** `prettier --check` on every changed file exits 0.
- **Credential token.** `grep -rliI credential helio-mcp/src | sort` lists 19 files. This equals both `evidence/credential-files-base.txt` and my own `git grep` at base.
- **`CredentialSurfaceEnumerationSpec`.** `sbt -J-Xmx3g -Dsbt.server.autostart=false testOnly ...` under `nice` passed: 3 succeeded, 0 failed, and the `hel1468-guard` summary was present.
- **Other repo guards.** All pass:
  - `node scripts/check-node-root-encoding.ts.mjs` (clean, 104 files) and its selftest.
  - `scripts/check-no-credential-in-agent-surface.mjs` (OK).
  - `scripts/check-schema-drift.mjs` (in sync).
  - The name-pinned jest guards (`chartTypeDescriptions`, `csvDataSourceSchema`, `verifyPayloads`, `requestPathGuard`, `server.scope`) passed inside the full run.

**Verbatim spot-checks**

- **Line multisets.** For each of the 8 production splits I compared the trimmed, non-blank line multiset of the base file against the facade plus its new modules.
  - Every "lost" line is the same line with `export ` added. Examples: `jsonResult`/`guarded`, the context budget/details helpers, the fixture builders, the verify helpers, provider seals.
  - The only exceptions are import lines and the `HelioApi` class header and constructor (now `HelioApiBase`, `protected readonly http`).
  - Every "added" line is an import or export, a header doc comment, a sub-registrar frame or call, or `runReadChecks(client)`.
  - One doc comment was reworded, and it is accurate. On `RawCreateSourceResponse`, "Not exported" became "Exported only for the `helioApi/` modules (not re-exported from `helioApi.ts`)".
  - The test splits show the same pattern: lost lines are only helpers moved to `src/testing/` and import lines.
  - The large `context.test.ts` describe: its scoped fixtures (base lines 145-207) are byte-identical in both `context.outputs.test.ts` and `context.analyzeSteps.test.ts`.
- **HelioApi methods.** I compiled base and HEAD separately to scratch outDirs and walked the `HelioApi` prototype chain. The 89 method names and their `.length` arities are identical.
- **Runtime exports.** The runtime exports of `types`, `helioApi`, `tools/write`, `context`, `tools/outputs` and `oauth/provider` are identical at base and HEAD, with one exception: `context` gains `buildOutputSummariesByPipeline`. Design D6 states that exception. The `*_DOC` string values are equal.
- **`write.ts` order.**
  - `registerWriteTools` calls the registrars in this order: Source, then the inline csv/connector/REST block, then PipelineStep, then Dashboard, then the inline `update_panel_appearance`, then Edit, then Layout.
  - That matches the base order, and the identical ordered surface dump enforces it.
- **Module state.**
  - No production module-level definition is duplicated by the split. The only new same-name pairs (`config`, `harness`, `reply`, `makeFakeApi`) are test helpers in `src/testing/` that already existed separately in two base test files.
  - `DEFAULT_BUDGET_BYTES` and `MAX_IN_FLIGHT` each have one definition.
  - No new module value-imports its facade except the D6 `context.ts` / `contextBuild.ts` cycle. The `helioApi/*` imports of `../types.js` are `import type` of a type-only module.
- **D6 cycle.**
  - `contextBuild.ts` uses `MAX_IN_FLIGHT` and `buildOutputSummariesByPipeline` only inside function bodies.
  - I built the ESM to scratch and imported it in both orders, `contextBuild` first and `context` first. Both loaded, both resolved the same `buildWorkspaceContext` function, and both read `MAX_IN_FLIGHT` 6.
  - `MAX_IN_FLIGHT` is a `const`, not the hoisted function design D6 described. It is still load-safe because it is only used at call time.

### Phase 3: UI Review — N/A
No `frontend/**`, `ApiRoutes.scala`, `schemas/**` or `openspec/specs/**` changes. No servers were started.

### Overall: PASS

### Change Requests
None.

### Non-blocking Suggestions
- tasks.md 4.2 lists `evidence/jest-compare.txt`, but that file was not committed. The comparison is covered by `jest-base-names.txt` and `jest-head-names.txt` plus the summaries. Either add the file or drop the reference.
- design.md D6 calls the cycle "function-only", but `contextBuild.ts` also imports the `MAX_IN_FLIGHT` const from `context.ts`. It is safe (used only in function bodies, and proven in both load orders), but the design text could say so.
- `helioApi/types.ts` uses `import { type RunWarning } from "../runWarnings.js"`, where the repo style elsewhere is `import type { ... }`. This is cosmetic, and the import is elided either way.
