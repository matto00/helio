# Probe of the first root bundle (2026-12-28)

A detached scratch worktree at e41a68d38, `npm ci` in the three directories, then
the newest patch or minor of every root package that is in no family, with
`@playwright/test` and `eslint-plugin-react-hooks` left out. The worktree was
removed afterwards.

Installed: `@eslint/js` 9.39.5, `audit-ci` 7.1.3, `eslint` 9.39.5, `globals`
17.15.1, `jest` 30.5.2, `prettier` 3.10.3, `ts-jest` 29.4.16,
`typescript-eslint` 8.77.0. `eslint-plugin-react`, `husky` and `@types/jest` had
nothing newer inside their major.

| Check | Result |
| --- | --- |
| `npm run lint` | exit 0 |
| `npm run typecheck` | exit 0 |
| root jest, 2 workers | exit 0, 142 suites, 1432 tests |
| `npm run format:check` with prettier 3.10.3 | **exit 1, 39 files** |
| the same with prettier 3.9.0 | **exit 1, 39 files** |
| the same with prettier 3.8.5 | exit 0 |

So `prettier` 3.9 and later is a third minor that fails CI. It has the same
`ignore` rule as the other two (minor and major), and patches still come.

Not probed: the patch and minor updates of `frontend` and `helio-mcp`, and the
e2e suites (`@types/jest`, `jest` and the rest do not touch them).
