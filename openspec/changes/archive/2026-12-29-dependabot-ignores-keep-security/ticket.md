# HEL-2311: Dependabot: five ignore rules also hide security fixes

## Description

Owner decision, 2026-12-28. Five older rules in `.github/dependabot.yml` ignore versions with `versions:`. A rule like that also hides a security update that falls in its range. The rules HEL-2295 added use `update-types:`, which does not.

The five: `typescript` (>=7), `eslint` (>=10), `@eslint/js` (>=10), `js-yaml` (>=5) and `react-grid-layout` (>=2.3.0).

## Acceptance criteria

- A security update for each of the five arrives, or the file says why it cannot. Check this against GitHub's documentation, not from memory.
- The version updates we hold on purpose still don't arrive (HEL-1726 for the first four, HEL-1728 for `react-grid-layout`, whose range is a minor version).
- `check:dependabot` fails when someone adds a rule that hides security updates.

## Origin

origin_kind: followup
origin_ticket: HEL-2295

## Limits set by the driver

No workflow, permission, auto-merge or package version changes. No browser test, backend suite or dev server.

## Driver note

Driver note 2026-12-29: for `ignore`, GitHub's code (ignore_condition.rb, dependabot-core b6ba589ca) counts as the source, because the documentation says it only for `allow`. Proof on GitHub itself is only possible after the merge.
