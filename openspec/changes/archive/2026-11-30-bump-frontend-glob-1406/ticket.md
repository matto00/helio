# HEL-1909: Bump frontend glob to 14.0.6 for GHSA-qxr8-q827-836c (security audit red on main)

## Description

The `security` CI job has been red on main since the HEL-1900 merge (run 46574583129). A moderate advisory,
GHSA-qxr8-q827-836c (glob: `ignore` patterns lack the braceExpandMax limit), affects glob 13.0.5 to 14.0.5. The
frontend lockfile resolves glob 14.0.4, through jest (`@jest/core`, `@jest/reporters`, `jest-config`, `jest-runtime`)
and through `vite-plugin-pwa` > `workbox-build`. Every PR's security check fails until this is fixed.

The fix is glob 14.0.6 (released 2026-11-12). The `frontend/package.json` overrides already allow `^14.0.2`, so a
lockfile-only change should be enough.

## Acceptance criteria

- `frontend/package-lock.json` resolves glob 14.0.6 or later on every path. The frontend audit passes in CI with no
  new allowlist entry.
- The frontend build, `npm test` and the PWA build all still pass.
- No other dependency changes beyond what the bump needs. Any extra change is listed in the PR.

## Agent notes

- `npm ls glob` on main: jest paths show `glob@14.0.4 deduped`, workbox-build shows `glob@14.0.4 overridden`;
  `test-exclude` uses `glob@7.2.3` (not in the advisory range).
- The existing allowlist is in `frontend/.audit-ci.jsonc`; do not add this advisory to it.
- Prefer 14.0.6 over 14.0.7 (2026-11-29, under two weeks old) unless 14.0.6 fails.

## Restated scope (owner ruling, 2026-12-01T04:44Z, ticket-drift escalation)

The premise check found the root `package-lock.json` also resolves glob 14.0.4 (nested under `@jest/reporters`,
`jest-config`, `jest-runtime`; root overrides are also `^14.0.2`), and CI run 46574583129 failed both
"Frontend audit (root)" and "Frontend audit (frontend/)" on GHSA-qxr8-q827-836c. The owner chose
proceed-with-restated-scope. Binding acceptance criteria, in addition to the above:

- BOTH `package-lock.json` (root) and `frontend/package-lock.json` resolve glob exactly 14.0.6 on every path that was
  14.0.4 (test-exclude's glob 7.2.3 stays). Lockfile-only: no `package.json` change in either place.
- Both audits (`npx audit-ci --config .audit-ci.jsonc` at the root and in `frontend/`) are red on GHSA-qxr8-q827-836c
  on main and green after, with no new allowlist entry in either `.audit-ci.jsonc`.
- The frontend build, `npm test` (root and frontend) and the PWA build still pass.
- Any dependency change besides glob in either lockfile is listed in the PR.

## Restated scope 2 (owner ruling, 2026-12-01T05:09Z, executor escalation)

After the glob bump, a new critical advisory GHSA-ghv9-86vm-4v8m (cross-spawn >=7.0.0 <7.1.0, published
2026-12-01T02:58Z, first patched 7.1.0) fails the audits. All three lockfiles resolve cross-spawn 7.0.6; in
`helio-mcp/package-lock.json` it is a production dependency (via `@modelcontextprotocol/sdk`). The owner chose
widen-all-three-lockfiles. Binding acceptance criteria, in addition to the above:

- (Superseded by Restated scope 3: target is 7.1.2.) Lockfile-only: no `package.json` change anywhere; no allowlist
  entry in any `.audit-ci.jsonc`.
- (Corrected in Restated scope 3: not every step can be red before.) Audit steps: root, frontend and helio-mcp
  audit-ci (`npx audit-ci --config helio-mcp/.audit-ci.jsonc --directory helio-mcp` from the root), and the three
  production-only `npm audit --omit=dev --audit-level=moderate` steps (root, frontend, helio-mcp).
- helio-mcp's own `npm ci`, `typecheck` and `build` pass, and root jest (which collects `helio-mcp/src/**` tests) passes.
- Every side-effect resolution change is listed in the PR, including the root minimatch, path-scurry and lru-cache moves.
- If yet another advisory appears, escalate; do not widen scope further.

## Restated scope 3 (owner ruling, 2026-12-01T05:13Z, design-gate skeptic escalation)

The design-gate skeptic found cross-spawn 7.1.0 itself vulnerable: maintainer advisory GHSA-w3gc-668g-rf8f (high,
>=7.0.0 <7.1.1, patched 7.1.1), published on the repository 2026-11-28 but not yet in the global advisory database.
The owner chose retarget-7.1.2. Binding acceptance criteria, replacing the cross-spawn items of Restated scope 2:

- All three lockfiles (root, `frontend/`, `helio-mcp/`) resolve cross-spawn exactly 7.1.2 (never 8.x), plus glob 14.0.6
  as before. Lockfile-only; no allowlist entry anywhere.
- Audit baseline (correction): Restated scope 2's "every audit step the `security` job runs is red before" was the
  orchestrator's own wording, not the owner's ruling, and it cannot hold. On base 3c2bff186 the root and frontend
  production-only audits already exit 0 (glob and cross-spawn are dev-only there). Expected: RED before and GREEN after
  for root, frontend and helio-mcp audit-ci and the helio-mcp production-only audit; GREEN before and after (no
  allowlist) for the root and frontend production-only audits.
- The root minimatch 11.0.5 -> 11.0.8 move (nested under glob, from the glob re-resolve) is accepted and listed in the PR,
  with the path-scurry and lru-cache layout moves.

## Restated scope 4 (owner ruling, 2026-12-01T05:18Z, design-gate skeptic escalation, round 3)

The round-3 design-gate skeptic found four minimatch advisories published on the minimatch repository but not yet in
the global advisory database: GHSA-cf2h-pxjq-68xw (medium, 11.0.0-11.0.6), GHSA-c859-jr93-m5j4 (medium, 7.4.0-11.0.7),
GHSA-hqmv-qgp3-jx75 (medium, 11.0.3-11.0.7), all fixed by 11.0.8, and GHSA-3924-r96c-gp9w (low, 11.0.6-11.0.9, fixed
in 11.0.10). The owner chose widen-minimatch-11.0.8. Binding acceptance criteria, in addition to scopes 1-3:

- Every minimatch 11.x copy in the root and frontend lockfiles resolves exactly 11.0.8, the
  `@typescript-eslint/typescript-estree` copy included: root `node_modules/@typescript-eslint/typescript-estree/
  node_modules/minimatch` 11.0.5, root `node_modules/glob/node_modules/minimatch` (already 11.0.8), frontend
  `node_modules/minimatch` 11.0.5. The ruling answered a question about the 11.0.5/11.0.8 copies. The 3.1.5 and
  5.1.9 copies (required at `^3`/`^5`, outside every listed advisory range) stay unchanged. They cannot reach 11.0.8
  without an override, and the ruling forbids overrides.
- Lockfile-only. If a requirer's range does not admit 11.0.8, escalate; never add an override.
- GHSA-3924 (low) stays open by owner choice. The PR names it, and also names glob's repo-only GHSA-c6wh-w8c3-cv3g (low,
  `<= 14.0.5`, fixed by 14.0.6), whose literal range also covers test-exclude's glob 7.2.3. Neither is raised as a
  follow-up (the driver handles them).
- Any further advisory: escalate.

## Restated scope 5 (owner ruling, 2026-12-01T05:22Z, design-gate skeptic escalation, round 4)

The round-4 design-gate skeptic found brace-expansion GHSA-6jwq-xf8q-xcwh (high, CPU DoS; `<1.1.22`, `>=2.0.0 <2.1.8`,
`>=3.0.0 <3.0.10`, `>=4.0.0 <5.0.13`) and path-scurry GHSA-86h8-372j-hxmj (low, `<=3.0.1`), both published on the
package repos only. The owner chose widen-brace-expansion-and-path-scurry-3.0.2. Binding acceptance criteria, in
addition to scopes 1-4:

- Lockfile-only in root and frontend: every brace-expansion copy moves to its patched line. Root: 5.0.12 -> 5.0.13 and
  2.1.7 -> 2.1.8 (the latter via the existing `minimatch@3.1.5 > brace-expansion ^2.1.4` override, unchanged). Frontend:
  5.0.12 -> 5.0.13, 2.1.7 -> 2.1.8, 1.1.21 -> 1.1.22. There is no 3.x copy. path-scurry goes from 3.0.0 to exactly 3.0.2
  in both. If a requirer's range does not admit a target, escalate; never add or change an override.
- The owner's reading of "every minimatch copy" is accepted: every 11.x copy. The PR states this.
- **Stop rule (owner, effective 2026-12-01T05:22Z):** any further advisory found only on a package repo (not yet in
  the global advisory DB) is named in the PR and in the orchestrator's report to the driver. The driver files the
  follow-up. It is never escalated and never widens scope. An advisory that actually turns a CI audit step red still
  escalates.
