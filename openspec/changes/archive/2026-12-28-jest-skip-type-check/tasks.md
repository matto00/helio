## Standing Constraints

- [C1] No product behaviour change, no test removed or weakened, no new dependency, no edit to `.husky/pre-commit` or `ci.yml`.
- [C2] Commit first, then run each heavy check once through `gate-run.sh`; at most 2 Jest workers, `nice -n 19`.
- [C3] Planted errors are never left in a commit: after each one, `git status` is clean and HEAD hasn't moved.

## 1. Frontend

- [x] 1.1 Save the "before" emit of every file in the two compiled lists (scratch script), and a `vite build` file list with hashes
- [x] 1.2 Write `scripts/type-check-coverage.test.js` first; run it red because of `scripts/lib/rateWindowReset.spec.ts`; commit the raw red output
- [x] 1.3 Add `../scripts/**/*.ts` to `e2e/tsconfig.json`; the coverage assertion turns green and `npm run check:e2e-types` passes
- [x] 1.4 Set `isolatedModules` in `frontend/tsconfig.json`, `helio-mcp/tsconfig.typecheck.json` and `e2e/tsconfig.json`; all three type checks pass and the whole guard is green
- [x] 1.5 Change the root `jest.config.cjs` options and replace its NodeNext comment; adjust the frontend config's comments if needed; no ts-jest warning in the output
- [x] 1.6 Correct the comments D6 lists, in `helio-mcp/src` and the three frontend tests, and add the `CONTRIBUTING.md` lines; their diff shows comments only

## 2. Tests

- [x] 2.1 Compare the emit after the change with 1.1 and explain every difference in `measurements.md`; compare the `vite build` output
- [x] 2.2 Plant a type error in each of the eleven kinds of file in design.md's Proof; record the npm check red, Jest green, and the real hook refusing
- [x] 2.3 Remove the reason for one `@ts-expect-error` in each package; record the check red
- [x] 2.4 Guard mutations: D4 reverted, empty include, one `isolatedModules` removed, removed hook line, removed CI line, repointed npm script; each red
- [x] 2.5 Run both full Jest suites once on the committed code; compare titles and outcomes with the "before" runs
- [x] 2.6 Fill in `measurements.md` with every timed run, its load, and the comparison (the CI figure is added at delivery by the orchestrator)
