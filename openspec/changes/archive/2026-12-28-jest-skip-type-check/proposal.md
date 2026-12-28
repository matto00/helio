## Why

Jest type checks every file it compiles, and `typecheck`, `check:helio-mcp-types` and `check:e2e-types` check the same
files again in the commit hook and in CI. On a cold cache, as in CI, that second check is most of Jest's time: 497 s
against 192 s for the frontend suite and 59 s against 13 s for the root suite (2 workers, desktop, see `measurements.md`).

## What Changes

- Both Jest configurations compile each file on its own and no longer judge types.
- The separate type checks also refuse code that can't be compiled file by file.
- One gap closes: `scripts/lib/rateWindowReset.spec.ts` was type checked only by Jest. `check:e2e-types` now covers the
  TypeScript files under `scripts/`, with the same file-by-file rule.
- One small Jest test fails when a TypeScript file is in none of the separate type checks, or when the hook or CI stops
  running one of them.
- Comments that describe Jest's old type check are corrected.

## Capabilities

### New Capabilities

- `type-check-coverage`: which TypeScript files are type checked, by which checks, in the hook and in CI.

### Modified Capabilities

None.

## Impact

`jest.config.cjs`, `frontend/tsconfig.json`, `helio-mcp/tsconfig.typecheck.json`,
`e2e/tsconfig.json`, one new test under `scripts/`, comments in `helio-mcp/src` and three frontend tests, one paragraph in `CONTRIBUTING.md`.

## Non-goals

- No product behaviour change, no test removed, no new dependency, no other compiler.
- No change to the number of CI groups or their time limits.
