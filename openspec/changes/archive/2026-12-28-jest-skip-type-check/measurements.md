# Jest time with and without its own type check

Desktop, Ryzen 5 7600X, 2 Jest workers, `nice -n 19`, base commit c0708b141. "Cold" starts with an empty Jest cache
directory, "warm" is the same command straight after. "After" is the trial setting this change proposes. Load is the
1-minute average before and after the run (our own run accounts for 3 to 5).

| Suite | Setting | Round | Cold | Load | Warm | Load |
| --- | --- | --- | --- | --- | --- | --- |
| root | before | 1 | 58.8 s | 5.6 to 6.5 | 12.7 s | 6.5 to 6.3 |
| root | before | 2 | 61.9 s | 9.2 to 7.1 (another lane) | 14.3 s | 7.1 to 7.2 |
| root | after | 1 | 13.0 s | 5.7 to 5.5 | 11.5 s | 5.5 to 5.6 |
| root | after | 2 | 12.6 s | 7.2 to 6.5 | 11.2 s | 6.5 to 7.3 |
| frontend | before | 1 | 497.0 s | 6.3 to 4.0 | 185.5 s | 4.0 to 3.5 |
| frontend | before | 2 | 554.4 s | 5.8 to 9.9 (another lane) | 244.3 s | 9.9 to 9.2 (another lane) |
| frontend | before | 3 | 533.2 s | 9.4 to 7.5 (another lane) | 226.3 s | 7.5 to 9.6 (another lane) |
| frontend | after | 1 | 191.9 s | 3.5 to 3.9 | 193.6 s | 3.9 to 4.0 |
| frontend | after | 2 | 200.4 s | 4.0 to 7.1 | 185.3 s | 7.1 to 5.8 |

A cold run of both suites falls from 556 s to 205 s. Those are the round 1 figures, where no other
lane was working. A fully warm run doesn't change. CI always starts cold, but splits
the suites over 3 groups with 3 workers each, so its saving has to be read from the pull request's own CI run.
The runner's own lines for the table are in `evidence/times.txt`.

## Runs on the committed code (c75800a19)

The committed settings are the trial settings. These runs started with whatever cache the earlier runs had left, on a
loaded machine, so they are not part of the comparison above.

| Run | Jest time | Load (1-minute, before and after) |
| --- | --- | --- |
| root, inside the commit hook | 15.4 s | not recorded |
| frontend, inside the commit hook | 256.3 s | not recorded |
| root, gate `jest-root` | 16.0 s | 15.8 to 15.4 (other lanes) |
| frontend, gate `jest-frontend` | 220.3 s | 15.4 to 15.7 (other lanes) |

No ts-jest warning appears in the output of the commit or of either gate run.

## Titles and outcomes

`evidence/results-compare.txt` compares file, title and status of every test. Frontend: the same 14,195, all passed.
Root: the same 1,432, plus the 8 tests of the new `scripts/type-check-coverage.test.js`, all passed.

## Emitted code

Every file in the two compiled lists (251 root, 2,812 frontend) was compiled through ts-jest's own compiler before and
after, with source maps removed. All 251 root files are identical. 4 frontend files differ:

| File | Difference | Cause |
| --- | --- | --- |
| `features/commandPalette/model/ranking.ts` | `Tier.X` stays a property read of a real object, not an inlined number | A `const enum` compiled one file at a time is kept as an enum. Same values |
| `features/panels/ui/grid/story/StoryStackCard.tsx` | `react` is imported through the `__importStar` helper | See below |
| `test/echartsForReactCoreMock.tsx` | `require("react")` is now emitted | See below |
| `test/reactMarkdownMock.tsx` | `require("react")` is now emitted | See below |

The last three import `React` without using it as a value (types only, or not at all). With type information TypeScript
dropped that binding. Without it, TypeScript keeps a `React` import in a `.tsx` file that has JSX; a small probe with
`transpileModule` showed this for `.tsx` with JSX and not for `.tsx` without JSX or `.ts`. `react` is loaded by the JSX
runtime anyway.

`vite build`: the 79 files of `frontend/dist` have identical hashes before and after.

## Planted type errors

Each error was added to one committed file, Jest was run on a test that compiles it, then `git commit` of that file alone
was tried with the real hook. All 11 commits were refused at the type check shown (never at lint), HEAD did not move and
the tree was clean after restoring. The red npm check is the hook's own run of that script.

| Kind | File | Jest | Hook refused at |
| --- | --- | --- | --- |
| component | `frontend/src/shared/ui/AiNotice.tsx` | 3 passed | `typecheck` |
| `.test.ts` | `frontend/src/shared/ui/groupFieldsByNamespace.test.ts` | 8 passed | `typecheck` |
| `.test.tsx` | `frontend/src/shared/ui/EmptyState.test.tsx` | 11 passed | `typecheck` |
| mock | `frontend/src/test/remarkGfmMock.ts` | 5 passed | `typecheck` |
| Jest setup | `frontend/src/test/jest.setup.ts` | 8 passed | `typecheck` |
| helio-mcp source | `helio-mcp/src/tools/updateSchemas.ts` | 12 passed | `check:helio-mcp-types` |
| helio-mcp test | `helio-mcp/src/tools/updateSchemas.test.ts` | 12 passed | `check:helio-mcp-types` |
| helio-mcp test support | `helio-mcp/src/testing/blockProdFetch.ts` | 12 passed | `check:helio-mcp-types` |
| helio-mcp script | `helio-mcp/scripts/rateLimitRetry.ts` | 7 passed | `check:helio-mcp-types` |
| e2e support | `e2e/support/rateWindowReset.ts` | 4 passed | `check:e2e-types` |
| scripts spec | `scripts/lib/rateWindowReset.spec.ts` | 4 passed | `check:e2e-types` |

Removing the reason for one `@ts-expect-error` in `resourceNavigation.types.test.ts` and in `pipelinesHandlers.test.ts`
turned `typecheck` and `check:helio-mcp-types` red with TS2578 while both test files stayed green
(`evidence/ts-expect-error.txt`).

## The guard

Red before the fix (`evidence/guard-red.txt`), naming `scripts/lib/rateWindowReset.spec.ts`. On a disposable copy of the
committed tree (`evidence/guard-mutations.txt`), the unchanged copy passes and each of these fails: `scripts/` dropped
from the e2e include, an empty include, `isolatedModules` removed from the frontend config, a check removed from the hook,
a check removed from CI, and an npm script pointed at another config.

## Probes behind two comments

- Importing `helio-mcp/src/index.ts` from a test: ts-jest compiles it without a diagnostic, and Jest fails to parse the
  output (`Cannot use 'import.meta' outside a module`). Raw output: `evidence/probe-index-import.txt`.
- `same.test.ts` next to `same.test.tsx`: each gets its own output and both suites run with `--no-cache`, so they no
  longer collide. Raw output: `evidence/probe-same-name.txt`.

## Not measured here

The saving in CI. It is to be read from the pull request's `frontend-jest` legs at delivery.
