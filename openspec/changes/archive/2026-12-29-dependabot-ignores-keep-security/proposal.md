## Why

Five `ignore` rules in `.github/dependabot.yml` use `versions`, which also hides a security update in the ignored range.
`js-yaml` had four advisories against 4.x from June to
September 2026. Each got a fix in 4.x too, but a fix that exists only in a held version would never be offered to us.

## What Changes

- `typescript`, `eslint`, `@eslint/js`, `js-yaml` and `react-grid-layout` are held by `update-types`, which leaves
  security updates alone. The versions held today stay held.
- `typescript` keeps one rule; HEL-2295 already added its `update-types` rule.
- `check:dependabot` loses its exception for the five names, so every `versions` rule fails. An `allow` list fails too,
  because it limits security updates to the names in it.
- `docs/dependency-management.md` lists the five with the other held packages and says what a security fix in a held
  version does.

## Capabilities

### New Capabilities

(none)

### Modified Capabilities

- `dependabot-update-grouping`: no `ignore` or `allow` rule may hide a security update; the five exceptions end.

## Non-goals

- Taking any held version (HEL-1726, HEL-1728), or changing a package version.
- Any change to a workflow, to a permission or to the auto-merge.

## Impact

`.github/dependabot.yml`, `scripts/check-dependabot-groups*`, `docs/dependency-management.md`. Only GitHub can run the new
configuration, after the merge.
