## Why

Dependabot opened 85 version-update PRs in the 17.6 weeks to 2026-12-27 (4.8 a week), and they caused 255 full CI runs (14.5 a week, `evidence/prs.json`). 151 of those runs were on the 29 PRs that contained a major: no group sets `update-types`, so one major (parse5 8, audit-ci 8, json-schema-validator 3) keeps a whole group red, and every push to `main` that conflicts reruns it.

## What Changes

- One npm update block covers `/`, `/frontend` and `/helio-mcp`, so patch and minor updates from all three arrive in one weekly PR.
- Majors are in no group: each arrives as a PR of its own. The majors that wait today are held by named `ignore` rules, so that they stop rerunning CI and their packages' patches and minors arrive again; the green one (`upload-artifact` 7) is left for the owner. The sbt and GitHub Actions blocks get the same shape.
- The five declared families (echarts, redux, markdown, react, mcp-sdk) keep their own group at every level, so a family with a major still moves together. No name matches two groups. Today `@types/react` does, and Dependabot puts it in `dev-dependencies` (PRs 1289, 1448, 1516).
- `org.scala-sbt:sbt` stays outside the sbt bundle: a bump always fails CI until the Dockerfile pin is changed by hand.
- Three npm minors that are known to break CI are left out of the first bundle by an `ignore` rule that still lets security updates through.
- `check:dependabot` asserts the new shape, including HEL-901's assertion that a family's group holds only that family.
- `docs/dependency-management.md` says how the bundles work, how to find and leave out one bad update, and how to measure the result.

## Capabilities

### New Capabilities

(none)

### Modified Capabilities

- `dependabot-update-grouping`: bundles for patch and minor updates, one group per name, right-sized family groups, security updates never grouped.

## Impact

`.github/dependabot.yml`, `scripts/check-dependabot-groups*`, `docs/dependency-management.md`. No workflow, permission, runtime or dependency-version change. The new config can only be proven by GitHub after the merge.
