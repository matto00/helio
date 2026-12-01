## Why

Both `package-lock.json` (root) and `frontend/package-lock.json` resolve glob 14.0.4, inside the range of
GHSA-qxr8-q827-836c (13.0.5 to 14.0.5). The root and frontend `audit-ci` steps (moderate threshold) therefore both fail
the `security` CI job on main and on every PR (CI run 46574583129). A critical advisory published since,
GHSA-ghv9-86vm-4v8m (cross-spawn >=7.0.0 <7.1.0), fails the root, frontend and helio-mcp audits as well; all three
lockfiles resolve cross-spawn 7.0.6, a production dependency in helio-mcp.

## What Changes

- Frontend lockfile: move the single hoisted `node_modules/glob` entry (shared by `@jest/core`, `@jest/reporters`,
  `jest-config`, `jest-runtime` and `workbox-build`) from 14.0.4 to exactly 14.0.6, the first patched release.
- Root lockfile: move the three nested copies (`@jest/reporters`, `jest-config`, `jest-runtime` `node_modules/glob`)
  from 14.0.4 to exactly 14.0.6. (Scope widened by owner ruling on a ticket-drift escalation.)
- All three lockfiles (root, `frontend/`, `helio-mcp/`): move cross-spawn 7.0.6 to exactly 7.1.2 (owner rulings on the
  executor's and design skeptic's escalations: 7.1.0 fixes GHSA-ghv9 but is itself hit by GHSA-w3gc-668g-rf8f).
- Root and frontend lockfiles: move every minimatch 11.x copy to exactly 11.0.8 (root typescript-estree 11.0.5, frontend
  hoisted 11.0.5; root glob-nested copy already 11.0.8), fixing repo-published GHSA-cf2h/c859/hqmv (owner ruling
  2026-12-01T05:18Z). minimatch 3.1.5/5.1.9 copies are out of every advisory range and unchanged.
- Root and frontend lockfiles: every brace-expansion copy to its patched line (5.0.13 / 2.1.8 / 1.1.22) and path-scurry
  3.0.0 -> 3.0.2 (repo-published GHSA-6jwq high, GHSA-86h8 low; owner ruling 2026-12-01T05:22Z).
- Lockfile-only: the existing `glob: "^14.0.2"` overrides in both `package.json` files already admit 14.0.6, so neither
  `package.json` changes. Any transitive change glob 14.0.6 itself requires is listed in the PR.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

None. This is a dependency patch with no spec-level behavior change (`skip_specs: true`).

## Impact

- `package-lock.json`, `frontend/package-lock.json` and `helio-mcp/package-lock.json` only (plus this change dir).
- glob: dev/build tooling only. cross-spawn: dev tooling in root/frontend, but a production dependency of helio-mcp
  (via `@modelcontextprotocol/sdk`), so helio-mcp's build and tests are re-run.

## Non-goals

- No allowlist entry in either `.audit-ci.jsonc` for this advisory.
- No move to glob 14.0.7 or 15.x; no change to `test-exclude`'s glob 7.2.3 (outside the advisory range).
- No cross-spawn 8.x; no minimatch 11.0.9+/12.x (GHSA-3924, low, stays open by owner choice); no override or override edit; no further repo-only advisory widening (owner stop rule: named in the PR); no other dependency upgrades beyond the glob, cross-spawn, minimatch 11.x, brace-expansion and path-scurry targets.
