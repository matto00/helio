## Why

Two copies of the Scala code-quality check exist. Only the root `scripts/check-scala-quality.mjs` runs (pre-commit
hook and CI via `npm run check:scala-quality`). The fork `backend/scripts/check-scala-quality.mjs` is dead: no
`backend/package.json`, no reference in the live tree, last touched by HEL-851, and HEL-1896 already diverged the
live copy from it. A dead copy invites edits to the wrong file.

## What Changes

- Delete `backend/scripts/check-scala-quality.mjs`. It imports only `node:` built-ins, so no repo-local helper goes
  with it.
- No change to `package.json`, `.husky/pre-commit`, `.github/workflows/ci.yml`, or the root check.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

None. Pure tooling cleanup with no spec-level behavior change; the change sets `skip_specs: true`.

## Impact

- `backend/scripts/check-scala-quality.mjs` (removed). Nothing else.

## Non-goals

- Editing the root check or its self-test.
- Rewriting references in `openspec/changes/archive/**`: archived change history is a record of what was true then.
- Touching the other `backend/scripts/*` files (`check-openspec-hygiene*.mjs`, `check-spec-structure.mjs`, SQL).
