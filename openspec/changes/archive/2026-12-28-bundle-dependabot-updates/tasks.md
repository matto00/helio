## Standing Constraints

- [C1] Red first: the new self-test cases and the check on the OLD `dependabot.yml` are run and committed red (raw output as `.txt`) before the implementation; each new rule also has a mutation that turns it red.
- [C2] `.github/workflows/**` and `.husky/pre-commit` are not changed, and no live Dependabot PR is touched (no close, comment, rebase, merge or push).
- [C3] Every new assertion has a self-test case that checks the reason text; no file passes 400 lines; the check takes under 2 seconds.
- [C4] Local only: no push and no PR until the driver gives the CI slot.

## 1. Evidence first

- [x] 1.1 `evidence/prs.json`: a compact copy of the last 100 Dependabot PRs (number, dates, state, branch, CI run count, dependencies with level and type) built from the scratch data, no PR bodies
- [x] 1.2 `evidence/replay.mjs`: replays `prs.json` through the check's own parser and matcher for a given config file, as in design Decision 7 (blocking by open group PRs, both models, PRs, updates and CI runs a week); output for the old file, and for a file with a second major group that shows the drop, saved as `.txt`
- [x] 1.3 Probe the root patch/minor set (latest versions, majors, families and the two left-out packages excepted) in a detached scratch worktree: lint, typecheck, format check and root jest. Any further minor that fails is named in `evidence/first-bundle-probe.md` and gets the same `ignore` rule. The worktree is removed afterwards
- [x] 1.4 New self-test cases written and run red, and the new rules red on the old `dependabot.yml`; raw output committed as `.txt`

## 2. The check

- [x] 2.1 `directories` support (also in `main()` of `check-dependabot-groups.mjs`, where a listed directory without a `package.json` becomes an error), `exclude-patterns`, the one-group rule, the `markdown` family for `/` (with a comment that says why it has one member)
- [x] 2.2 The family-only rule (HEL-901), the update-level rules, the coverage rules, the security rule, the unknown-key rule. Self-test cases include a major group beside the bundle and the root `react-markdown`
- [x] 2.3 The old six self-test cases still hold (adapted only where the config shape needs it), new cases green, mutation runs recorded

## 3. The configuration

- [x] 3.1 `.github/dependabot.yml` as in design Decisions 1 to 5; every comment in it true
- [x] 3.2 Validated against the SchemaStore schema with ajv; output in `evidence/`, with a list of what only GitHub can confirm after the merge
- [x] 3.3 Replay output for the new file saved; the figures agree with the doc and the PR text

## 4. The how-to

- [x] 4.1 `docs/dependency-management.md`: "Cadence" brought up to date, a section "When a bundle is red" (rerun, find, leave out, take back in, the held majors and the two held minors in one list, take a major, what to look at after the merge), and "Measuring it" with the command, the expected values and the date 2027-01-31
- [x] 4.2 The steps tried on paper on #1516 and #1447 and written to `evidence/how-to-dry-run.md`

## 5. Checks

- [x] 5.1 `check:dependabot`, its self-test, `check:dependabot-auto-merge:selftest`, lint, format check and `check:openspec` green
