## Context

`frontend/package.json` overrides pin `glob: "^14.0.2"` under `@jest/reporters`, `jest-config`, `jest-runtime` and
`workbox-build`. The lockfile hoists one `node_modules/glob@14.0.4` that every one of those paths (and `@jest/core`)
dedupes to; `node_modules/test-exclude/node_modules/glob@7.2.3` is separate and outside the advisory range. The root
`package.json` has the same `^14.0.2` overrides (`@jest/reporters`, `jest-config`, `jest-runtime`), and the root lockfile
holds three NESTED glob 14.0.4 copies under those packages (no hoisted `node_modules/glob`), plus test-exclude's 7.2.3.
The CI `security` job runs `audit-ci --config .audit-ci.jsonc` (moderate threshold) at the root and in `frontend/`;
both failed on GHSA-qxr8-q827-836c (glob 13.0.5..14.0.5), which is not allowlisted and must not be. The root scope was
added by owner ruling (proceed-with-restated-scope) on the Setup ticket-drift escalation.

The npm registry has 14.0.5, 14.0.6 (2026-11-12), 14.0.7 (2026-11-29) and 15.0.0 (2026-11-30). A plain
`npm update glob` would pick 14.0.7, the newest `^14.0.2` match, which the ticket asks to avoid.

**Cross-spawn widening (owner ruling 2026-12-01T05:09Z).** GHSA-ghv9-86vm-4v8m (critical, cross-spawn >=7.0.0 <7.1.0,
published 2026-12-01T02:58Z) appeared after the glob red run. Root (`audit-ci ^7.0.3`, `eslint ^7.0.6`, `execa ^7.0.3`)
and frontend (`audit-ci`, `execa`) hold a dev-only `node_modules/cross-spawn@7.0.6`; helio-mcp holds it as a PRODUCTION
dependency via `@modelcontextprotocol/sdk ^7.0.5`. No package.json overrides cross-spawn; every range admits 7.1.x
(published 2026-11-28; 7.1.1, 7.1.2 and 8.0.0 also exist). CI also runs helio-mcp audit-ci and three no-allowlist
production-only `npm audit --omit=dev` steps (ci.yml 550-580). helio-mcp tests are collected by the root jest config.

## Goals / Non-Goals

**Goals:** every glob 14.0.4 path in the root AND frontend lockfiles at exactly 14.0.6; root and frontend audit-ci
green with no new allowlist entry; frontend build (incl. PWA), root and frontend `npm test` still green; minimal diffs.

Also: cross-spawn exactly 7.1.2 in all three lockfiles; every `security` audit step (3 audit-ci + 3 prod-only) green after.

**Non-Goals:** `package.json` edits, glob 14.0.7/15.x, cross-spawn 8.x (ESM-only, Node >= 22.13), any upgrade beyond
glob, cross-spawn, minimatch 11.x, brace-expansion and path-scurry.

## Decisions

1. **Target exactly 14.0.6, lockfile-only.** Resolve with npm's date cutoff so the newest `^14.0.2` match is 14.0.6:
   `npm update glob --package-lock-only --before=2026-11-13` (or an equivalent lock-only resolve pinned to 14.0.6),
   run separately at the root and in `frontend/`.
   Alternatives: `npm update glob` (picks 14.0.7, rejected by the ticket); editing the override to `14.0.6` (touches
   `package.json` with no need); hand-editing `version`/`resolved`/`integrity` (fragile, misses dependency-range
   changes). If the date-cutoff resolve changes anything besides glob and packages glob 14.0.6 itself newly requires,
   that is a stop: report it rather than shipping it. **As executed (cc62a4d38):** the root re-resolve also moved the
   nested minimatch 11.0.5 -> 11.0.8 (dev, `node_modules/glob/node_modules/minimatch`) and hoisted path-scurry 3.0.0 /
   lru-cache 11.5.3 (layout only). This crossed the stop rule; the owner accepted it (2026-12-01T05:13Z, Restated
   scope 3) on condition it is listed in the PR.
2. **Red first.** Record and commit both `audit-ci` runs (root and `frontend/`) on the unmodified base (expect exit 1
   naming GHSA-qxr8-q827-836c) as `.txt` transcripts in this change dir before any lockfile change; the green runs
   after are committed the same way.
3. **Prove the dependency delta.** For each lockfile, compare `packages` keys/versions before vs after and list every
   changed entry; `npm ls glob` after `npm ci` (root and frontend) must show only 14.0.6 plus test-exclude's 7.2.3.
4. **Behavioral proof.** After `npm ci` on the new lockfile: `npm run build`, the PWA build (whatever script exercises
   workbox-build's glob; `npm run build` via vite-plugin-pwa generates the service worker), `npm run lint`,
   `npm run typecheck` and `npm test` in `frontend/`, plus root `npx jest` (the root half of root `npm test`; the root
   lockfile's glob serves the root jest). No servers, DB or e2e are needed: no runtime code changes.

5. **cross-spawn 7.1.2, lockfile-only** (owner ruling 2026-12-01T05:13Z; 7.1.0 is hit by maintainer advisory
   GHSA-w3gc-668g-rf8f, high, <7.1.1, not yet in the global DB). 7.1.2 (2026-11-29T03:57Z) is the newest `^7` match and
   8.0.0 is outside `^7`, so `npm update cross-spawn --package-lock-only` (optionally `--before=2026-11-29T04:30:00Z`) in
   each of root, `frontend/`, `helio-mcp/`; fall back to an exact lock-only resolve to 7.1.2, never 8.x. Stop rule: only
   `node_modules/cross-spawn` should change (7.1.x deps are identical to 7.0.6's); any `which`/`path-key`/
   `shebang-command` movement is listed in the PR. Audit baseline on base 3c2bff186: RED before / GREEN after for root,
   frontend, helio-mcp audit-ci and the helio-mcp production-only audit; GREEN before and after for the root and
   frontend production-only audits (dev-only packages; "every step red before" was the orchestrator's mis-statement).
   helio-mcp `npm ci`, `typecheck`, `build`; root jest for helio-mcp tests. Any further advisory: per Decision 8 / C3.

6. **minimatch 11.0.8, lockfile-only** (owner ruling 2026-12-01T05:18Z). 11.x copies: root
   `@typescript-eslint/typescript-estree/node_modules/minimatch` 11.0.5 (range `^10.2.2`, overridden to `^11.0.1`, admits
   11.0.8), root `glob/node_modules/minimatch` 11.0.8 (`^11.0.5`), frontend hoisted `node_modules/minimatch` 11.0.5
   (`^11.0.5` from glob). 11.0.8 (2026-11-11T09:50Z) is the newest `^11` under `--before=2026-11-12`; resolve lock-only
   (e.g. `npm update minimatch --package-lock-only --before=2026-11-12`, or delete only the 11.x entries and
   `npm install --package-lock-only --before=2026-11-12` as in cc62a4d38), never 11.0.9+. Stop rule: the minimatch
   3.1.5 / 5.1.9 copies (outside every advisory range) must not change; if a requirer would need an override, stop and
   escalate. Hoisting/dedupe of the 11.x copies is acceptable and listed. General rule (as Decision 5): only the
   targeted entries (minimatch 11.x, plus brace-expansion/path-scurry per Decision 7) should change; any other movement
   (`@isaacs/nonrecursive-glob-match`, balanced-match, lru-cache, minipass, ...) is a stop to report, not ship. GHSA-3924 (low) stays open by owner choice; the
   PR names it and glob GHSA-c6wh (test-exclude glob 7.2.3 note), without follow-ups.

7. **brace-expansion and path-scurry, lockfile-only** (owner ruling 2026-12-01T05:22Z). Targets: root
   `node_modules/brace-expansion` 5.0.12 -> 5.0.13 (`^5.0.12`), root `minimatch/node_modules/brace-expansion` 2.1.7 ->
   2.1.8 (requirer minimatch 3.1.5 says `^1.1.7`, the existing root override `minimatch@3.1.5 > brace-expansion ^2.1.4`
   governs it; it is left unchanged); frontend 5.0.12 -> 5.0.13 (`^5.0.12`), 2.1.7 -> 2.1.8 (filelist minimatch
   `^2.0.1`), 1.1.21 -> 1.1.22 (test-exclude minimatch `^1.1.7`); `node_modules/path-scurry` 3.0.0 -> 3.0.2 (glob
   `^3.0.0`) in both. Use date cutoffs / exact lock-only resolves per target (as cc62a4d38 did), never a newer line
   than named: path-scurry 3.0.3 exists (04:30:09Z), so use `--before=2026-11-29T04:25:00Z` or an exact pin, never the
   minimatch `--before=2026-11-12` cutoff in a step that re-resolves path-scurry; brace-expansion 5.1.x exists and is
   excluded. Collateral checks diff each resolve step against the previous lockfile state, not base. A range that does not admit a target
   is an escalation; no override is added or edited. Any non-target collateral move is listed (stop if unexplained).
8. **Advisory stop rule (owner, 2026-12-01T05:22Z).** A further advisory found only on a package repository (global DB
   404) is named in the PR and the orchestrator report; no escalation, no widening. Only an advisory that turns a CI
   audit step red escalates. Known open, to name in the PR: GHSA-3924-r96c-gp9w (minimatch low, 11.0.8 in range),
   GHSA-c6wh-w8c3-cv3g (glob low; literal range covers test-exclude glob 7.2.3).

## Risks / Trade-offs

- glob 14.0.6 may raise its own dependency ranges (e.g. minimatch); any such change is listed in the PR. If it pulls a
  package that is itself advisory-flagged, audit-ci shows it.
- The picomatch allowlist (HEL-1751) is path-scoped by package head; a lockfile reshuffle could alter paths. The green
  audit-ci run is the check.

## Planner Notes

- Self-approved: lockfile-only bump of a dev/build-only transitive dependency; no new external dependency, no API or
  architecture change, so no Planning escalation.
- Self-approved: `skip_specs: true`, matching prior advisory bumps (e.g. `2026-10-06-bump-sharp-ghsa-advisory`).
