# HEL-1996: Merge-time guard against duplicate Flyway migration versions

## Description

HEL-1857 and HEL-1858 each added a Flyway migration numbered V153. Each PR passed CI on its own. Once both merged, Flyway refused to start with `Found more than one migration with version 153`, and every backend and e2e job on main failed until HEL-1991 renamed one to V154.

Nothing checks migration versions against the target branch at merge time. Each lane took "the next free V" from origin/main before the other lane merged.

## Acceptance criteria

- [ ] A required check fails when a branch adds a migration under `backend/src/main/resources/db/migration/` whose version (`V<n>__`) already exists on the target branch. It also fails when two files in the merged tree share a version.
- [ ] It covers the case that broke main: two open PRs that each pass alone, where the second one merges after the first. The design states how the check sees the other merge. For example, it runs against the PR's merge ref at merge time (no merge queue), or it is a required check that re-runs when the base branch changes. It also states why a stale green result cannot let the second PR merge.
- [ ] A test proves the check goes red on a reproduction of the V153 case: a branch adds a migration with a version the base already has. A mutation that disables the check shows the test can fail.
- [ ] The check names the clashing files and the next free version in its failure message.

## Notes

- origin_kind: followup; origin_ticket: HEL-1991.
- Today the only protection is a manual step in the lane brief: re-run `git ls-tree origin/main backend/src/main/resources/db/migration/` right before the auditor merges. This ticket replaces that step with a check.
- `main` requires the `ci-complete` status check (see MISTAKES.md). A new guard has to feed into it, or be added as a required check itself.
- Reproduction evidence: `openspec/changes/archive/2026-12-06-renumber-duplicate-v153-migration/evidence/red-duplicate-v153.txt`.

## Merge-time facts established at Setup (read-only `gh api`, 2026-12-06)

- `main` has no classic branch protection (`GET branches/main/protection` is 404). Ruleset 14964282 ("main - no delete", default branch) enforces deletion, non-fast-forward, and `required_status_checks: [ci-complete]` with `strict_required_status_checks_policy: false`: a PR need NOT be up to date with main to merge, so its `ci-complete` result can be from a merge ref computed before a sibling merged.
- The repo is user-owned and public; GitHub merge queues are available only to organization-owned repositories, so no merge queue.
- `ci.yml` runs on `push: main` and `pull_request: main`; `ci-complete` needs `[frontend, backend, security, e2e, e2e-prod-build, docker-image]`.
