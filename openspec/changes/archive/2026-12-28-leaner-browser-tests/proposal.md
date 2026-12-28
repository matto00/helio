# Make the browser tests cheaper without losing a check

## Why

About 2,047 Playwright tests cost about 225 runner minutes per CI run. Most of the cost is the same check repeated in both
themes and at many sizes. The owner approved the cuts on 2026-12-27 (audit HEL-2297).

## What Changes

- Layout and behaviour tests run in one theme. Tests of colour or contrast keep both.
- A new jest stylesheet test fails when a theme rule sets anything other than colour, image or shadow.
- Fewer repeats: dashboard background contrast, dialog scroll extent, Home load, Home placeholder, phone pipeline sweeps.
- Tests that only save pictures go, except the copies that are the only check of something.
- Outdated waits go. Two faulty tests and two flaky tests are fixed.
- The 768 px every-step-kind sweep runs weekly instead of on each pull request.
- `e2e/shard-weights.tsv` is regenerated for the smaller suite.

## Capabilities

None added or modified: no product behaviour changes (`skip_specs: true`). One sentence in `openspec/specs/home-page/spec.md`
that says which widths the e2e asserts is corrected in place.

## Impact

`e2e/**`, one new jest test under `frontend/src/theme/`, comments in `.github/workflows/e2e-slow.yml`. No product code.
