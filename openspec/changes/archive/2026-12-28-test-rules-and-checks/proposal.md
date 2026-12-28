## Why

One CI run grew from 38 to 369 runner minutes in three months, and browser tests are 80% of that growth. The owner
decided six test rules on 27 December 2026. They need one home that every delivery agent reads, and a check for the parts
a script can see.

## What Changes

- `CONTRIBUTING.md` gets one section, `## Test rules`: the six rules, an example for each, what counts as new, how to
  answer the check, and what the check can't see.
- New `test-rules.json`: 45 seconds, 350 runner minutes and the five labels.
- New `npm run check:test-rules` (plus `:selftest`), in the commit hook and in CI's `frontend` job. It fails on:
  - a new browser test without a label;
  - a new browser file named after a ticket;
  - a new loop over themes or sizes without a reason;
  - a removed test (browser, jest or backend) without a named survivor or a `behaviour removed: <what>` note.
- Text that contradicts the rules is corrected: the `@prod-build` texts, `e2e/README.md`, and any
  line found in `DESIGN.md` or `MISTAKES.md`.

## Capabilities

### New Capabilities
- `test-rules-check`: the check that holds a change to the owner's test rules, and the settings file it reads.

### Modified Capabilities

None.

## Impact

`CONTRIBUTING.md`, `e2e/README.md`, `test-rules.json`, `scripts/`, `package.json`, `.husky/pre-commit`,
`.github/workflows/ci.yml` (the `frontend` job's checkout depth and two steps). No product code.

## Non-goals

- Enforcing the two time limits (HEL-2307) or building the nightly run (HEL-2306).
- Renaming or labelling existing browser tests, or editing any e2e spec.
- Judging whether a label, a reason, a survivor or a note is true: the reviewers do that.
