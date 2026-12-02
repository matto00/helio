## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `ac7c6523ef556f592ef9bd072aa0af7b8c708a31` against the live-resolved base
`933101537929b710b09cb8e26d2806fbf9439bfb` (`resolve-review-base.sh`, exit 0; merge-base = base).
Spawn-cwd guard: `READY ambient=/home/matt/Development/helio branch=task/split-helio-mcp-large-files/HEL-1945`.
All scratch output: `/home/matt/Development/helio/.concertino/scratch/HEL-1945/skeptic/`. No servers started (no UI).

### What I verified (with evidence)

- **Scope.** `git diff --name-only base...HEAD` outside `helio-mcp/` and this change dir: empty. No backend,
  frontend, schema or golden change (`git diff base HEAD -- helio-mcp/src/__golden__`: empty).
- **AC1, line counts.** `git ls-files 'helio-mcp/*.ts' | xargs wc -l`: no file over 400. The largest is
  `src/context.realistic.test.ts` (386), then `oauth/provider.ts` (382). Before/after counts are in
  `evidence/line-counts-{before,after,compare}.txt` for the PR body. The ticket says 15 files at 7b07fac3d; at
  base 933101537 there are 16, and all 16 are split.
- **AC2, tool surface byte-identical (my own run, both sides).** I extracted base `helio-mcp/src` with
  `git archive` into scratch, ran the branch's `dumpToolSurface.ts` against it, and ran it again at HEAD.
  `cmp` says IDENTICAL (249209 bytes each; 79 tools, 1 resource). That dump is also byte-identical to the
  committed `evidence/surface-base.json`. The committed `surface-red.txt` shows the dump does detect a
  one-description change.
- **AC2, runtime export sets.** I imported each facade with tsx at base and at HEAD: `types`, `helioApi`,
  `tools/write`, `context`, `contextBudgetFixture`, `tools/outputs` and `oauth/provider`. Every set is equal
  except `context.ts`, which gains `buildOutputSummariesByPipeline`. Design D6 states that exception.
- **Verbatim moves.** I wrote my own trimmed-line multiset diff of each base file against its facade plus new
  modules, for all 8 production files and all 8 test files.
  - The only lost lines are declarations that gained `export`, import lines, the `HelioApi` class header and
    constructor (now `HelioApiBase`, `protected readonly http`), and one reworded doc comment
    (`RawCreateSourceResponse`'s "Not exported").
  - The only added lines are imports and re-exports, header docs, class/registrar frames and their calls, and
    `await runReadChecks(client)`.
  - `context.test.ts`'s large describe is wrapped in an identically titled outer describe in its sibling file,
    and its scoped fixtures are copied verbatim (design D8).
- **AC3, jest (my own run, both sides).** I ran `nice -n 19 npx jest helio-mcp/ --maxWorkers=3 --json` twice:
  - **Base:** in the main checkout, which I confirmed is at 933101537: 90 suites, 1011 tests, 0 failed.
  - **HEAD:** in the worktree: 101 suites, 1011 tests, 0 failed.
  - **Names:** the multiset of full names (ancestorTitles + title) is EQUAL. Nothing is base-only or head-only,
    and there are no duplicate names.
- **AC3, typecheck and lint.**
  - `npm run check:helio-mcp-types`: rc 0.
  - `npx eslint helio-mcp --max-warnings=0`: rc 0.
  - `prettier --check` on every changed helio-mcp file: clean.
  - `tsc -p tsconfig.build.json` (the Dockerfile build path) to a scratch outDir: rc 0, and `src/testing/**` is
    still excluded.
- **AC4, CredentialSurfaceEnumerationSpec.** I proved this mechanically rather than trusting a cached sbt replay
  (see notes).
  - The spec's assertion is `filesContainingToken(helio-mcp/src, "credential") == allowedMatches.keySet`. It is a
    case-insensitive substring match over every file found recursively.
  - `grep -rliI credential helio-mcp/src` at HEAD lists 19 files. That list equals the base `git grep` set AND
    the 19 paths extracted from the spec's allow-list (`diff` empty).
  - No new file contains the token, and every allow-listed file keeps one.
- **Other name-pinned guards.**
  - `node scripts/check-node-root-encoding.ts.mjs`: clean, 104 files. `buildOutputSummariesByPipeline` is still
    in `context.ts:111`, matching KNOWN_EXEMPTIONS.
  - `requestPathGuard`, `verifyPayloads`, `chartTypeDescriptions`, `csvDataSourceSchema` and `server.scope` are
    all green inside the full jest run above.
- **D6 import cycle (context.ts <-> contextBuild.ts).**
  - I loaded it with tsx in both orders. Both resolved the same `buildWorkspaceContext`,
    `buildOutputSummariesByPipeline` was a function, and `MAX_IN_FLIGHT` was 6.
  - `contextBuild.ts` uses the imported values only inside function bodies (lines 133 and 155).
- **Tool registration order.** The ordered surface dump is identical, so the sub-registrar call order in
  `registerWriteTools` preserves the base order.
- **AC5, fold-in of open split tickets.** Per the driver override in `ticket.md`, this is raised to the driver
  at Delivery and is not this run's job. Nothing to verify in code.
- **Debugging law.** Not applicable: this is not a bug fix.

### Verdict: CONFIRM

### Non-blocking notes
- `evidence/credential-surface-spec.txt` shows `elapsed time: 2 s, cache 100%, 30 disk cache hits`. That run may
  be a replayed sbt 2 cache result (CLAUDE.md warns about this). It is therefore weak evidence on its own:
  `helio-mcp/src` is not an sbt input, so a replay would not notice changes there. The claim holds anyway on the
  mechanical proof above (the allow-list equals the HEAD file set). This is not a gate defect, because the
  evaluator also independently checked the credential file set against base. Future waves should run it via
  `testFull`/a non-cached invocation or attach the set comparison.
- Stale prose pointers outside helio-mcp now point at `context.ts` for symbols that moved to `contextBuild.ts`:
  `buildWorkspaceContext` and `fetchAllOutputs`. The pointers are in
  `backend/.../WorkspaceContextService.scala:24`, `frontend/.../outputsService.ts:18` and
  `outputsService.test.ts:2`. They are comments only and out of this wave's scope. The `context.ts` facade still
  re-exports `buildWorkspaceContext`, so the pointers still roughly lead to the right file. A later wave could
  touch them up.
- The evaluator's own notes stand: `jest-compare.txt` is named in tasks.md 4.2 but not committed, and D6 calls
  the cycle "function-only" when `MAX_IN_FLIGHT` is a const. Both are cosmetic.
