# The how-to, tried on paper on two real red bundles

Steps of "When a bundle is red" in `docs/dependency-management.md`, followed with
the PR descriptions, check lists and job logs as they were on 2026-12-28. Nothing
was done to either PR, and the `npm install` of step 3 was not run.

## #1516, frontend dev dependencies, 15 updates

| Step | Result |
| --- | --- |
| 1 flaky? | No. `frontend-jest (1)` and `ci-complete` are red with a module error. |
| 2 find | The log says `Must use import to load ES Module: .../node_modules/parse5/dist/index.js`. The table lists `parse5` 7.3.0 to 8.1.1. |
| 3 confirm | `(cd frontend && npm install parse5@7.3.0)`, then `npm --prefix frontend test`. |
| 4 leave out | `parse5`, `semver-major` only. That rule is now in the file. |
| 5 rest | The other 14 are not left waiting: the majors among them are held or arrive alone, and the patches and minors are in the bundle. |

## #1447, root dev dependencies, 11 updates

| Step | Result |
| --- | --- |
| 1 flaky? | No. `frontend`, `security`, all 14 `e2e` legs and `e2e-prod-build` are red. |
| 2 find | Three different reasons, so three packages: 48 `react-hooks/refs` lint errors (`eslint-plugin-react-hooks` 7.1.1), the `audit-ci` step (`audit-ci` 8.1.0), and `playwright install-deps` in the e2e legs (`@playwright/test` 1.66.1). |
| 3 confirm | Lint and audit can be put back and run locally. The e2e legs cannot without servers: the step says to skip and let CI answer. |
| 4 leave out | Three rules: minor and major for the two minors, major for `audit-ci`. All are now in the file. |

`prettier` 3.10.3 is in the same PR and did not show in its CI: the `frontend` job
stopped at lint, before the format check. The local probe found it
(`first-bundle-probe.md`).

## What the paper run changed in the text

- A PR can hold more than one bad package, so step 2 says so.
- Some checks cannot run locally, so step 3 can be skipped.
- The failing step can be the tool itself, not a line of our code.
