## Context

Measured at base af2a9bbea (premise check `.concertino/runs/HEL-1986/evidence/premise-validation.md`, corrected by
design skeptic round 1, `skeptic-design-1.md`):

- Global DB: GHSA-c6wh-w8c3-cv3g, medium, glob `<= 14.0.5`, first patched 14.0.6.
- Root and `frontend/` lockfiles: hoisted `node_modules/glob` 14.0.6 (patched) and
  `node_modules/test-exclude/node_modules/glob` 7.2.3 (dev, flagged); `helio-mcp/package-lock.json` has no glob.
  Hoisted minimatch: root 3.1.5, frontend 11.0.8. Hoisted brace-expansion: root 2.1.8, frontend 5.0.13.
  test-exclude 6.0.0 has a nested minimatch 3.1.5 (frontend; root uses the hoisted 3.1.5).
- babel-plugin-istanbul: the lockfiles hold 7.0.1 (`test-exclude ^6.0.0`). **8.0.0 exists** (2026-04-09,
  `test-exclude ^7.0.1`) and its `lib/index.js` is byte-identical to 7.0.1's (skeptic diff): upstream already ships
  this plugin code against test-exclude 7. The plugin calls only `shouldInstrument(file)` (minimatch, no glob).
- test-exclude releases: 6.0.0 (glob ^7.1.4, minimatch ^3.0.4; `promisify(require('glob'))`, default-export
  minimatch), 7.0.2 (2026-02-22; glob ^10.4.1, minimatch ^10.2.2; `const { glob } = require('glob')` then
  `glob.sync(...)` / `await glob(...)`, `const { minimatch } = require('minimatch')`), 8.0.0 (glob ^13.0.6).
  glob 14.0.6's CJS export is `glob` with `.sync` attached; minimatch 11.0.8 exports a named `minimatch`.
- Advisories (global DB, `gh api '/advisories?ecosystem=npm&affects=...'`): minimatch GHSA-c859-jr93-m5j4 (medium,
  7.4.0..11.0.7), GHSA-g3hv-75wg-m249 (medium, 7.0.0..<11.0.1), GHSA-hqmv-qgp3-jx75 (medium, 11.0.3..11.0.7),
  GHSA-cf2h-pxjq-68xw (high, 11.0.0..11.0.6), GHSA-3924-r96c-gp9w (low, 11.0.6..11.0.9). So every minimatch 10.x is
  moderate-flagged and 11.0.8 carries only the low GHSA-3924 (below the `moderate` audit threshold; HEL-1910's item).
  brace-expansion 5.x: the newest moderate+ range ends below 5.0.12, so 5.0.13 is clean.
- Release dates (HEL-1910 two-week rule): glob 14.0.6 2026-11-12, 14.0.7 11-29; minimatch 11.0.8 11-11, 11.0.9 11-16,
  11.0.10 11-30; brace-expansion 5.0.13 11-11, 5.1.0 11-23, 5.1.2 11-30. Cutoff `--before=2026-11-13` admits exactly
  glob 14.0.6, minimatch 11.0.8, brace-expansion 5.0.13.
- npm `audit fix` proposes a semver-major ts-jest downgrade: rejected.
- Coverage path: neither `jest.config.cjs` nor `frontend/jest.config.cjs` sets `coverageProvider`, so `--coverage`
  instruments through `@jest/transform` > babel-plugin-istanbul > test-exclude. Coverage is not run in CI.

## Goals / Non-Goals

**Goals:** root and frontend `audit-ci` green with no new allowlist entry; the three production-only audits and the
helio-mcp audit-ci stay green; jest coverage still works; root and frontend jest suites green; lockfile diff limited
to the test-exclude subtree.

**Non-Goals:** any ts-jest/jest/babel-plugin-istanbul version change; test-exclude 8.x; any minimatch version bump
(HEL-1910); `.audit-ci.jsonc` edits; any helio-mcp change.

## Decisions

1. **One override entry, both `package.json` files:**
   `"test-exclude": { ".": "^7.0.2", "glob": "^14.0.6", "minimatch": "^11.0.8" }`.
   The skeptic verified npm accepts the `"."` form for this transitive package. test-exclude 7 with its own ranges
   would add glob 10.x (GHSA-c6wh) and minimatch 10.2.6 (GHSA-c859, GHSA-g3hv), so both children are overridden to the
   versions already present in each lockfile.
   - **Why not test-exclude 6 + glob override (option 2):** 6.0.0 uses glob 7's default-export callback API and
     minimatch's default export, both removed in glob >= 9 / minimatch >= 9.
   - **Why override test-exclude, not babel-plugin-istanbul ^8:** overriding the plugin still needs the same glob and
     minimatch children overrides on test-exclude, and moves one more package; 8.0.0's identical `lib/index.js` is
     cited as the upstream evidence that the 7.0.1 code runs on test-exclude 7.
   - **Why `^11.0.8`, not an exact `11.0.8`:** HEL-1910's acceptance criterion moves every minimatch 11.x copy to
     11.0.10 lockfile-only from 2026-12-14. An exact pin would block that; a caret lets HEL-1910's lockfile update
     cover this path. Release age is enforced by the `--before` cutoff (Decision 2), not by the range.
   - **HEL-1910 scope (self-approved, stated explicitly):** no minimatch version is bumped or added; test-exclude's
     minimatch moves 3.1.5 -> 11.0.8, a version both lockfiles already hold, whose only advisory is GHSA-3924 (low,
     HEL-1910's open item). The PR body names this new 11.0.8 path so HEL-1910's bump includes it.
   - **Why not an allowlist (option 3):** a patched resolution exists.
2. **npm resolves, never hand edits.** After the `package.json` edit, run
   `npm install --package-lock-only --before=2026-11-13` in `frontend/` and at the root. Expected `packages` changes
   (the executor lists the actual changes per lockfile vs base and compares):
   Exact expected change set (reproduced by design skeptic round 2, `skeptic-design-2.md`):
   - Root: `packages[""].license` ISC -> GPL-3.0-only (metadata-only sync of the lockfile's root entry to
     `package.json`, which HEL-1960 changed without re-locking; every root `npm install` writes it; expected, not a
     stop); hoisted `fs.realpath`, `inflight`, `once`, `path-is-absolute`, `wrappy` removed;
     `node_modules/test-exclude` 6.0.0 -> 7.0.2; `node_modules/test-exclude/node_modules/glob` 7.2.3 removed;
     `node_modules/test-exclude/node_modules/minimatch` 11.0.8 added (reuses hoisted `@isaacs/nonrecursive-glob-match`);
     `node_modules/test-exclude/node_modules/brace-expansion` 5.0.13 added (hoisted is 2.1.8).
   - Frontend: hoisted `fs.realpath`, `inflight`, `once`, `path-is-absolute`, `wrappy`, `concat-map` removed;
     `node_modules/test-exclude` 6.0.0 -> 7.0.2; nested `node_modules/test-exclude/node_modules/{glob 7.2.3,
     minimatch 3.1.5, brace-expansion 1.1.22, balanced-match 1.0.2}` removed (glob and minimatch dedupe to the hoisted
     14.0.6 / 11.0.8).
   - **Stop rule:** any `packages` change not in the list above for that lockfile, or any non-`packages` lockfile
     change, is a stop: report, do not ship.
   - The cutoff `--before=2026-11-13` is deliberately stricter than two weeks before today (2026-11-20): a later cutoff
     would admit minimatch 11.0.9, a minimatch bump HEL-1910 defers. Do not "correct" it.
3. **Red first.** Before any edit, run `npx audit-ci --config .audit-ci.jsonc` at the root and in `frontend/` on the
   unmodified worktree, expect exit 1 naming GHSA-c6wh-w8c3-cv3g, and commit the transcripts as `.txt` in this change
   dir's `evidence/`. Record the baseline coverage file set (Decision 4) before the change too.
4. **Coverage proof.** (a) Resolution: `node -e` resolving `test-exclude` from `babel-plugin-istanbul`'s directory
   prints 7.0.2, and resolving `glob` and `minimatch` from test-exclude's directory prints 14.0.6 and 11.0.8 (root and
   frontend); record test-exclude 7's actual `require('glob')`/`require('minimatch')` lines and confirm they match
   the Context bullet (named `glob` with `.sync`, named `minimatch`). (b) Behaviour: before and after, run
   `npx jest --coverage --coverageReporters=json-summary --coverageDirectory=<main-checkout scratch path>` on two or
   three small existing test files (frontend, and one root-level equivalent); the sorted file keys of
   `coverage-summary.json` must be identical and non-empty. (b) mostly proves test-exclude loads and does not throw,
   since jest passes `exclude: []`; (a) is the stronger proof. (c) `npm ls glob` and `npm ls minimatch` show no glob
   7.x and no minimatch 10.x.
5. **Audit + suite gates.** After `npm ci` (root and `frontend/`): all three audit-ci commands CI runs (root,
   frontend, `--directory helio-mcp`) and the three production-only audits (as in ci.yml) exit 0; transcripts
   committed as `.txt`. Root `npx jest` and frontend `npm test` (3 workers, `nice -n 19`), frontend `npm run lint` and
   `npm run typecheck` green. No servers, DB or e2e: no runtime code changes.

## Risks / Trade-offs

- test-exclude 7's defaults come from `@istanbuljs/schema` (unchanged); Decision 4(b) guards the instrumented set.
- The HEL-1751 picomatch allowlist is path-scoped by package head; a reshuffle could alter paths. Green audit-ci is
  the check.
- The override is a version floor, not a suppression: a future advisory on test-exclude 7, glob 14 or minimatch 11
  still fails audit. It can be dropped once jest's chain requires babel-plugin-istanbul >= 8 with patched children.

## Planner Notes

- Self-approved: dev-only transitive override in the existing nested-override pattern; no new external dependency.
- Self-approved: reusing minimatch 11.0.8 for test-exclude (no version bump; HEL-1910 untouched; named in the PR).
- Self-approved: `skip_specs: true`, as prior advisory bumps (HEL-1909).
- Round 1 skeptic corrections applied: minimatch 10.x advisories, babel-plugin-istanbul 8.0.0, stop rule, release-age
  cutoff, `glob.sync` wording.
