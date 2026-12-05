## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `761ef1cf26b6cea41f22a87b8da7dc814595c574` against the live-resolved base `af2a9bbeaa4202f63c9ce7df8748910acccf4d63`
(commits 5ccd97587 red evidence, 761ef1cf2 fix). I re-ran every gate below myself in the worktree after a fresh
`nice -n 19 npm ci` at the root and in `frontend/` (both exited 0). Tool output is in the main checkout's
`.concertino/scratch/HEL-1986/eval1/`.

### Phase 1: Spec Review — PASS
Issues: none.

- AC1 (root/frontend audit-ci and the production audits pass): all six CI security commands, as written in
  `.github/workflows/ci.yml`, exit 0 (see Phase 2). None of the output mentions GHSA-c6wh-w8c3-cv3g.
- AC2 (newer test-exclude or an override, no permanent allowlist): one `overrides."test-exclude"` entry
  `{".": "^7.0.2", "glob": "^14.0.6", "minimatch": "^11.0.8"}` in both `package.json` files. `.audit-ci.jsonc` is
  untouched.
- AC3 (coverage still works): reproduced independently (see Phase 2).
- AC4 (choice recorded for HEL-1910): the choice and its reason are recorded in `files-modified.md`, "Option chosen",
  ready for the PR body. The driver posts it, per the brief.
- Lockfile `packages` diff vs base, computed by a script that compares each entry: it equals design.md Decision 2's
  per-lockfile list exactly, with no extra or missing entry and no top-level (non-`packages`) key change.
  - Root: `""` license ISC -> GPL-3.0-only. Removed `fs.realpath`, `inflight`, `once`, `path-is-absolute`, `wrappy`,
    and `test-exclude/node_modules/glob` 7.2.3. `test-exclude` 6.0.0 -> 7.0.2. Added
    `test-exclude/node_modules/minimatch` 11.0.8 and `test-exclude/node_modules/brace-expansion` 5.0.13 (both dev).
  - Frontend: removed `concat-map`, `fs.realpath`, `inflight`, `once`, `path-is-absolute`, `wrappy`, and the nested
    `test-exclude/node_modules/{glob 7.2.3, minimatch 3.1.5, brace-expansion 1.1.22, balanced-match 1.0.2}`.
    `test-exclude` 6.0.0 -> 7.0.2.
- Scope: `git diff --stat` vs base touches only `package.json`, `package-lock.json`, `frontend/package.json`,
  `frontend/package-lock.json` and the change dir.
- Tasks 1.1–2.5 are all checked off and match what was done.
- CONSTRAINTS C1–C3 (workflow-state.md) are honored.
  - C1: scope as above.
  - C2: no allowlist entry and no ts-jest/jest/babel-plugin-istanbul version change. Neither version moved in either
    lockfile diff.
  - C3: the npm registry publish times of the new versions are all before the 2026-11-13 cutoff: test-exclude 7.0.2
    on 2026-02-22, minimatch 11.0.8 on 2026-11-11, brace-expansion 5.0.13 on 2026-11-11, glob 14.0.6 on 2026-11-12.
- Red first: commit 5ccd97587 comes before the fix. `evidence/audit-red-{root,frontend}.txt` show `exit=1` and
  "Failed security audit due to moderate vulnerabilities", naming c6wh 14 times in the root transcript and 15 in the
  frontend one.

### Phase 2: Code Review — PASS
Issues: none.

Fresh gate runs (all exit 0):
- `npx audit-ci --config .audit-ci.jsonc` at the root and in `frontend/`. `npx audit-ci --config
  helio-mcp/.audit-ci.jsonc --directory helio-mcp`. `npm audit --omit=dev --audit-level=moderate` at the root, in
  `frontend/` and in `helio-mcp/`. The yellow "Consider not allowlisting paths: GHSA-fc5q..." note also appears in the
  base red transcripts, so this change did not cause it.
- Root `npx jest --maxWorkers=3`: 127 suites, 1288 tests passed.
- Frontend `npm test` (3 workers): 1096 suites, 11361 tests passed.
- Frontend `npm run lint`, `npm run typecheck`, root `npm run format:check`, and `npm --prefix frontend run build`.
- The worktree is clean after all runs (`git status --porcelain` is empty).

Resolution and coverage proofs (my own probe, anchored at each tree's cwd):
- From `babel-plugin-istanbul`, `test-exclude` resolves to 7.0.2. From test-exclude, `glob` resolves to 14.0.6
  (hoisted) and `minimatch` to 11.0.8, at the root and in `frontend/`.
- test-exclude 7's `index.js:4-5` reads `const { glob } = require('glob')` and `const { minimatch } =
  require('minimatch')`, which matches design.md.
- Runtime check: I constructed `new TestExclude({cwd})` in both trees.
  - `shouldInstrument` gives true for `src/x.ts`, false for `src/x.test.ts`, and false for a `node_modules` path.
  - `globSync()` and the async `glob()` both return non-empty lists. So the glob 14 API works under test-exclude 7,
    beyond the `shouldInstrument`-only path the plugin uses.
- `npm ls glob minimatch test-exclude` shows test-exclude@7.0.2 (overridden), glob@14.0.6 only, and no glob 7.x or
  minimatch 10.x in either tree. The remaining minimatch 3.1.5 (root) and 5.1.9 (frontend) were already there.
- I re-ran the coverage commands (`--coverage --coverageReporters=json-summary`). The frontend files were aggregate,
  blankLabel and outputFreshness; the root files were jest-local-caps and jest-timing-capture. My sorted
  `coverage-summary.json` keys are identical to the committed `evidence/coverage-files-before-*.txt` and
  `coverage-files-after-*.txt`, and non-empty: 5 frontend files plus `total`, 2 root files plus `total`.

Code-quality checklist: this is a dependency-only change with no source, so the code-quality and design-standard
[mechanical] rules have nothing to apply to.
- The override uses the existing nested-override pattern already in both `overrides` blocks.
- Lockfiles were resolved by npm: the lockfile diff matches what npm produces, including the root license metadata
  sync.
- No over-engineering and no dead code.

### Phase 3: UI Review — N/A
This is a dev-only dependency override plus lockfile re-resolution. No `frontend/src`, routes, schemas or specs
changed, and nothing changes at runtime. The `frontend/package.json` path matches the trigger only by glob. On the
orchestrator's instruction and lane constraint C14, no servers, DB, Playwright or UI review were started. The
production build was run and passes.

### Overall: PASS

### Change Requests
None.

### Non-blocking Suggestions
- The PR body should name the new test-exclude -> minimatch 11.0.8 path so that HEL-1910's bump to 11.0.10 covers it.
  `files-modified.md` already says so; carry it into the PR body as planned.
