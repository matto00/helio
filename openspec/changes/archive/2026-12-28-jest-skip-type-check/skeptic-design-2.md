## Skeptic Report — design gate (round 2, skeptic-design-2.md)

### What I verified (with evidence)
- Read ticket, proposal, design, tasks, spec, measurements and the round 1 report (`prior-reports.sh`: count=1).
- Coverage, with my own prototype of the D5 guard (`git ls-files` against the config parser's file lists, empty lists
  would show): 3,697 tracked `.ts`/`.tsx` files outside `openspec/`; parsed lists 2,875 / 280 / 541. Exactly one file
  uncovered: `scripts/lib/rateWindowReset.spec.ts`. With D4's include added: none. So the guard can go red and then green.
- D1, D3, D4 pass today: `tsc --noEmit --isolatedModules` for the frontend exit 0, helio-mcp exit 0, and the e2e options
  with `scripts/**/*.ts` and `isolatedModules: true` exit 0.
- Unchanged results: compared name, title and status of every test in the raw JSON of the cold runs, rounds 1 and 2.
  Root 1,432 and frontend 14,195, identical before and after, none not passed. This now covers the root suite's titles.
- `times.txt` matches every row in `measurements.md`.
- `.husky/pre-commit` runs `typecheck`, `check:e2e-types` and `check:helio-mcp-types`; `ci.yml` 102-104 (job `frontend`)
  runs the same three. The design edits neither file.
- D6's grep, run by me, finds every comment round 1 named. A wider search (`type.?check`, `excessively deep`, `tsc`,
  `@ts-expect-error`) found no further comment that this change makes false; the others already name `tsc` or
  `npm run typecheck`.
- The Proof section lists eleven kinds, counted; they include every kind in the compiled lists.

### Stated selection criterion
"the smallest setting that turns Jest's type check off, with nothing Jest used to catch left unchecked."

### Prior change requests
- skeptic-design-1.md #1: "**`e2e/tsconfig.json` doesn't get `isolatedModules`.** [...] Add the option to D4 and to task 1.3
  or 1.4; it passes today." — RESOLVED (D4: "The same file gets `isolatedModules: true`"; task 1.4 names all three configs;
  D5 asserts all three; passes in my run)
- skeptic-design-1.md #2, first argument: "**Comments outside `helio-mcp/src` that this change makes false aren't
  covered.** [...] Add at least: `resourceNavigation.types.test.ts:22-25` [...] `resourceSearch.test.ts:75-78` [...]
  `store.test.ts:14-20`" — RESOLVED (D6's second bullet names all three; task 1.6 and the proposal's Impact include them)
- skeptic-design-1.md #2, second argument: "In helio-mcp, take the list from `git grep -nE 'ts-jest|TS2589|type-check'`: it
  is nearer twenty files than "about a dozen", and includes test headers and files that don't mention `write.ts`." —
  RESOLVED (D6 uses a wider pattern, says "about twenty", "tests included", and "`write.ts` or a proposal file")
- skeptic-design-1.md #2, third argument: "In `scheduleTools.ts:3-12` the claim that importing `write.ts` in a test kills
  node, so that surface is "untestable by this route", also ends here." — RESOLVED (D6 names it and asks for one import
  as the check)
- skeptic-design-1.md #3: "**The planted-error list misses two kinds of file that Jest compiles.** [...] Add both to the
  Proof section and to task 2.2 (which says "nine")." — RESOLVED (`helio-mcp/scripts` and `e2e/support` are in the Proof
  list; it and task 2.2 say eleven)

### Criterion drift
Unchanged, word for word.

### Verdict: CONFIRM

### Non-blocking notes
- Task order: 1.3 says the guard turns green, but D5 also has it assert `isolatedModules`, which only arrives in 1.4. Make
  the red run in 1.2 show the uncovered-file failure by name, and expect full green after 1.4.
- Task 2.4's list of mutations leaves out "D4 reverted" from the Proof section. The 1.2 red run covers it if the test
  doesn't change afterwards; otherwise repeat it.
- `measurements.md` and the design's emit comparison rest on the trial configs. The final config differs in path only, but
  2.5 must run on the committed configs, and the untracked trial files must be gone before the final gate.
