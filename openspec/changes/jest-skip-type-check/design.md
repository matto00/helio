## Context

See proposal.md for the reason. Facts established before this design (commit c0708b141, ts-jest 29.4.6 root and 29.4.9
frontend, TypeScript 5.9.3):

- ts-jest skips type information only when the resolved TypeScript options hold `isolatedModules: true`
  (`config-set.js`: `this.isolatedModules = parsedTsConfig.options.isolatedModules`). The ts-jest option of the same name
  still works but prints a deprecation warning.
- The root config passes inline options (`module: NodeNext`). ts-jest merges them over the root `tsconfig.json`, which it
  finds by itself, so today's root check is strict (corrected at implementation: an earlier draft said no file was
  read). With a Node16/NodeNext `module` and `isolatedModules`, ts-jest compiles with
  `tsTranspileModule`, which follows `helio-mcp/package.json` (`"type": "module"`) and emits ES modules. Jest runs
  CommonJS here, so NodeNext has to go. Today's emit is CommonJS already (`fixupCompilerOptionsForModuleKind`).
- Files Jest compiles, logged by a wrapper around the transformer on a run without a cache: 2,812 (frontend) and 251 (root).
  `tsc --listFilesOnly`: 2,912 (frontend), 280 (helio-mcp), 549 (e2e). Only `scripts/lib/rateWindowReset.spec.ts` is in none.
- All three checks are in the hook, after the report-only exit, and in CI's `frontend` job, which `ci-complete` needs.
  `scripts/check-precommit-ci-parity.mjs` allows no conditions in the hook besides that exit.
- `tsc --noEmit --isolatedModules` passes today for all three projects. The one `const enum` (`ranking.ts`) is used in its
  own file only.
- Before and after, all 14,195 frontend and 1,432 root tests have the same titles and outcomes.

## Goals / Non-Goals

**Goals:** the smallest setting that turns Jest's type check off, with nothing Jest used to catch left unchecked.

**Non-Goals:** another transformer (swc, esbuild); changing emit targets; a Jest-only copy of the frontend tsconfig.

## Decisions

**D1. Frontend: `isolatedModules: true` in `frontend/tsconfig.json`.** ts-jest reads that file. It also reaches `tsc`,
which is wanted: Vite and Jest both compile one file at a time, and with this line the type check refuses code that
neither can compile correctly (re-exported types without `type`, imported ambient const enums). ESLint's parser doesn't
load the tsconfig. Vite's output must be shown unchanged. *Alternative:* a `tsconfig.jest.json`. It is narrower, but adds a
file, and the type check would accept code that Jest miscompiles.

**D2. Root: inline options `{ module: "CommonJS", esModuleInterop: true, isolatedModules: true }`.** Same module format as
today's emit; NodeNext implied `esModuleInterop`. `target` stays ts-jest's default as now. The long NodeNext comment is
replaced by a short one: Jest doesn't check types; `check:helio-mcp-types` does, with the package's own options.

**D3. helio-mcp: `isolatedModules: true` in `tsconfig.typecheck.json` only.** Same reason as D1. The package build uses
`tsconfig.build.json` and is untouched.

**D4. Close the gap: `e2e/tsconfig.json` also includes `../scripts/**/*.ts`.** The one file there imports
`e2e/support/rateWindowReset`, and Jest's types already resolve from the root. Checked: it passes and takes 5 s in all.
It includes the whole folder so a second TypeScript file there is covered too. The same file gets `isolatedModules: true`,
for D1's reason: this check is the only one for that spec and for `e2e/support/rateWindowReset.ts`, both of which Jest
compiles. The project passes with it.

**D5. A permanent guard, as one root Jest test (`scripts/type-check-coverage.test.js`).** Until now any test file anywhere
was type checked by being run; D4's file shows how a file ends up outside every check without anyone noticing. The test
lists tracked `.ts`/`.tsx` files (`git ls-files`, minus `openspec/`), parses the three tsconfigs with TypeScript's config
parser (no program, so it is fast), asserts that no list is empty, and names every file in none. It also asserts that
the three npm scripts still point at those configs, that all three set `isolatedModules`, and that `.husky/pre-commit` and the `frontend` job in `ci.yml` run
them. Cheapest level that sees the fault; no existing test covers it (`check-precommit-ci-parity` proves the hook is a
subset of CI, not that these checks exist). `git ls-files` runs with the repository root as its working directory; the
test asserts that known files from each area are in the list, so a listing of only `scripts/` fails.

**D6. Comments.** Every comment that says ts-jest judges types is corrected, wherever it is. The list comes from
`git grep -nE 'ts-jest|TS2589|TS2578|type-check|compile graph' -- frontend/src helio-mcp scripts e2e`, each hit read:

- About twenty `helio-mcp/src/tools` files (tests included) say a module is split because `write.ts` or a proposal file is
  too expensive or too deep to type check under ts-jest, and `scheduleTools.ts` says importing `write.ts` in a test
  kills node. That was true when each module was split out and no longer is. It had already stopped being true before
  this change (the old config, type check on, passes on those imports), and when or why it stopped is not established.
  The comments say so and name no cause or end date. Files that only point at another header need no edit if that
  header is corrected and the pointer still reads true.
- `resourceNavigation.types.test.ts`, `resourceSearch.test.ts` (an unused `@ts-expect-error` no longer fails the suite,
  `npm run typecheck` fails) and `store.test.ts` (a circular type that ts-jest reported when the test was written).
- `server.ts`'s note on `import.meta` stays true in substance (CommonJS output can't hold it).

Corrections are short and in the past tense, and no code moves. `CONTRIBUTING.md`'s Pre-Commit Policy gets two or three
lines: Jest doesn't check types, and which of the three commands covers which files.

## Proof

- Planted type errors, one per kind: component, `.test.ts`, `.test.tsx`, a mock in `frontend/src/test`, `jest.setup.ts`,
  helio-mcp source, a helio-mcp test, `helio-mcp/src/testing` support, `helio-mcp/scripts`, `e2e/support`,
  `scripts/lib/*.spec.ts` (eleven kinds). For each: the named check is red, and a
  real `git commit` of only that file is refused by the hook on that check. Jest on the same planted file is green, which
  shows the check has moved.
- A type-level assertion: removing the reason for one `@ts-expect-error` in `resourceNavigation.types.test.ts` and in
  `pipelinesHandlers.test.ts` turns the separate check red (TS2578).
- Emitted code: compile every file from both lists the old and the new way and compare. Explain every difference.
- Titles and outcomes compared with the runs before the change; `vite build` output compared.
- The guard: red with D4 reverted, with an empty include, without one `isolatedModules`, and with a hook or CI line removed.
- The saving in CI: read from the pull request's `frontend-jest` legs against recent runs on main, at delivery.

## Risks / Trade-offs

- [A developer running only Jest no longer sees type errors] -> The hook and CI still do; the editor does; documented.
- [ts-jest checked with its own options and file order, so it could report an error `tsc` doesn't] -> One case was
  recorded: the circular type `store.test.ts` describes. The old config no longer reports it on the base commit (a probe
  importing `store.ts` by value passes), and it has no effect at run time. No current case is known.
- [The report-only exit skips the type checks] -> It only applies to files under `openspec/changes/`, which Jest doesn't
  compile.
- [`import` kept or dropped differently] -> The emit comparison covers it, not only the green suite.
- [Other changes land in `.husky/pre-commit`, `ci.yml`, `CONTRIBUTING.md`] -> This change edits neither the hook nor
  `ci.yml`, and `CONTRIBUTING.md` in one place.

## Gate-Chain Implications Checklist

For HEL-2302 no hook file and no script the hook names changes, but the hook runs the changed configs (`e2e/tsconfig.json`
is named in `check:e2e-types`) and the new test. The same pull request carries HEL-2308, which drops one allowlist entry
from `scripts/check-tokens.mjs` (a read-only check of CSS files), and HEL-2295, whose own design answers these questions
for `scripts/check-dependabot-groups*`. The answers below hold for all of them.

- **What does it execute?** The same commands. The new test runs `git ls-files` and TypeScript's config parser.
- **What environment does it inherit, and from where?** The hook's, git variables included. `git ls-files` then reads the
  index being committed, which is the wanted list.
- **Does it write anything outside its own sandbox?** No. Jest's cache stays where it was, under a new key.
- **Does it behave differently from a linked worktree than from a main checkout?** No; paths come from `__dirname`.
- **What happens on its first run?** Jest compiles everything again once, because the cache key changed.

## Planner Notes

Self-approved: D1 over a Jest-only file, D4 in the e2e check instead of a fourth tsconfig, D5 as a permanent test.
