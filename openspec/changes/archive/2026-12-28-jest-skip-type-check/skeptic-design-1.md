## Skeptic Report — design gate (round 1, skeptic-design-1.md)

### What I verified (with evidence)
- Compiled lists against `tsc --listFilesOnly` lists (`comm` over the scratch files): 2,812 + 251 compiled; the only file
  outside all three checks is `scripts/lib/rateWindowReset.spec.ts`. The same holds for every tracked `.ts`/`.tsx` file
  outside `openspec/`. The design's claim is correct.
- Compiled files by kind: `frontend/src` (.ts, .tsx), `frontend/src/test`, `helio-mcp/src` (243), `helio-mcp/scripts` (6),
  `e2e/support/rateWindowReset.ts` (1), `scripts/lib` (1).
- Hook (`.husky/pre-commit` 19-21) and CI (`ci.yml` 102-104, job `frontend`) run all three checks; `publish-helio-mcp.yml`
  runs `check:helio-mcp-types` before its Jest step.
- D4 works: `e2e` options plus `scripts/**/*.ts` plus `isolatedModules: true` passes, exit 0, 4.5 s.
- ts-jest `config-set.js` in both packages: `this.isolatedModules = this.parsedTsConfig.options.isolatedModules ?? false`,
  and the ts-jest option of that name warns that it is deprecated. D1's and D2's mechanism is right.
- Raw result JSON, round 1 cold: frontend 14,195 passed before and after (titles and outcomes identical by `cmp`), root
  1,432 passed before and after (totals only). `times.txt` matches the `measurements.md` table.
- Probe: `import { A } from "./a"; export { A };` where `A` is a type. With `e2e/tsconfig.json`'s options: exit 0. With
  `--isolatedModules` added: TS1205, exit 2.

### Stated selection criterion
"the smallest setting that turns Jest's type check off, with nothing Jest used to catch left unchecked."

### Verdict: REFUTE

The approach is sound. Three gaps contradict the artifacts' own promises. All are small edits.

### Change Requests
1. **`e2e/tsconfig.json` doesn't get `isolatedModules`.** The proposal says "The separate type checks also refuse code that
   can't be compiled file by file", and the spec says "The type checks SHALL refuse code that can't be compiled that way".
   D1 and D3 do this for the frontend and helio-mcp. D4 and tasks 1.3/1.4 leave the third check out, although it becomes
   the only check for two files Jest compiles: `scripts/lib/rateWindowReset.spec.ts` and `e2e/support/rateWindowReset.ts`.
   The probe above shows that this check accepts a type re-export the other two would refuse. Add the option to D4 and to
   task 1.3 or 1.4; it passes today.
2. **Comments outside `helio-mcp/src` that this change makes false aren't covered.** The proposal promises that comments
   describing Jest's old type check are corrected, and the owner's scope names them, but D6 and task 1.6 only list
   helio-mcp. Add at least:
   - `frontend/src/shared/chrome/resourceNavigation.types.test.ts:22-25`: TS2578 is described as "failing the suite". After
     this change Jest stays green and only `npm run typecheck` fails.
   - `frontend/src/features/commandPalette/model/resourceSearch.test.ts:75-78`: the same claim.
   - `frontend/src/store/store.test.ts:14-20`: a circular type reference that "only surfaces when `store.ts` itself is
     ts-jest's per-file compilation entry point"; that no longer happens.
   In helio-mcp, take the list from `git grep -nE 'ts-jest|TS2589|type-check'`: it is nearer twenty files than "about a
   dozen", and includes test headers and files that don't mention `write.ts`. In `scheduleTools.ts:3-12` the claim
   that importing `write.ts` in a test kills node, so that surface is "untestable by this route", also ends here.
3. **The planted-error list misses two kinds of file that Jest compiles.** The acceptance criterion asks for each kind. The
   nine kinds omit `e2e/support/*.ts` (reached through the scripts spec, covered by a different check than its neighbours'
   suite) and `helio-mcp/scripts/*.ts` with its tests (a separate `include` entry in `tsconfig.typecheck.json`). Add both to
   the Proof section and to task 2.2 (which says "nine").

### Non-blocking notes
- The guard could also assert `isolatedModules` in the three parsed configs. It already parses them, so this costs one
  line and keeps the third spec requirement from lapsing silently.
- CI's saving can only be read from the pull request's run (`measurements.md` says so), but no task does it. Add a delivery
  step, so the owner's "about 100 s per CI run" estimate gets an answer.
- `CONTRIBUTING.md`'s Pre-Commit list shows only `npm run typecheck`. The planned lines are a good place to name
  `check:e2e-types` and `check:helio-mcp-types` too.
- In the guard, run `git ls-files` with its working directory set to the repository root, not `scripts/`: it lists only
  below its working directory, and the "list is not empty" assertion would not notice that.
