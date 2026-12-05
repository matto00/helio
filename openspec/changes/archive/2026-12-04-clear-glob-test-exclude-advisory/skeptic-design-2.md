## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD af2a9bbeaa4202f63c9ce7df8748910acccf4d63 (base; the change dir is untracked). Scratch for this
round: `/home/matt/Development/helio/.concertino/scratch/HEL-1986/skeptic-r2/`.

### What I verified (with evidence)

- **Round 1 CRs 1, 2, 4, 5 and 6 are addressed in the artifacts.** The minimatch override, the corrected advisory
  list, `--before=2026-11-13`, the babel-plugin-istanbul 8.0.0 premise and the `glob.sync` wording are all present.
  CR3 (stop-rule consistency) is mostly addressed. See Change Request 1.
- **Simulation of the exact planned override.** I added
  `"test-exclude": {".": "^7.0.2", "glob": "^14.0.6", "minimatch": "^11.0.8"}` to scratch copies of the root and
  frontend `package.json`, then ran `npm install --package-lock-only --ignore-scripts --before=2026-11-13` on each.
  Both exited 0. Transcripts: `skeptic-r2/{root,frontend}-install.txt`.
- **audit-ci, simulated lockfiles:** root exits 0 and frontend exits 0, each printing "Passed npm security audit."
  **audit-ci, base lockfiles:** both exit 1 citing GHSA-c6wh-w8c3-cv3g, which confirms the red premise. I used the
  main checkout's `node_modules/.bin/audit-ci` with each `.audit-ci.jsonc`. Transcripts:
  `skeptic-r2/audit-{root,frontend,base-root,base-frontend}.txt`.
- **Production-only audits** (`npm audit --omit=dev --audit-level=moderate`) on the simulated lockfiles: root and
  frontend both exit 0 with "found 0 vulnerabilities". helio-mcp is untouched.
- **Resolved versions match Decision 2's list:** test-exclude 7.0.2, glob deduped to the hoisted 14.0.6, minimatch
  11.0.8 (nested in root, deduped to the hoisted 11.0.8 in frontend), and brace-expansion 5.0.13 nested in root.
  The root nested minimatch reuses the hoisted `@isaacs/nonrecursive-glob-match` 1.1.0, so no new entry is created.
  The `packages` diff (`skeptic-r2/{root,frontend}-lockdiff.txt`) is:
  - root: `""` license metadata **ISC -> GPL-3.0-only**; fs.realpath, inflight, once, path-is-absolute and wrappy
    removed; test-exclude 6.0.0 -> 7.0.2; nested glob 7.2.3 removed; nested minimatch 11.0.8 added; nested
    brace-expansion 5.0.13 added.
  - frontend: concat-map, fs.realpath, inflight, once, path-is-absolute and wrappy removed (hoisted); test-exclude
    6.0.0 -> 7.0.2; nested glob 7.2.3, minimatch 3.1.5, brace-expansion 1.1.22 and balanced-match 1.0.2 removed.
  - Lockfile keys outside `packages` are identical in both files. No hoisted package changes version, and nothing
    under jest, ts-jest, typescript-eslint or babel moves.
- **The root `license` change is outside the stated scope, but it cannot be avoided and does no harm.** At base, the
  root `package.json` says `"license": "GPL-3.0-only"` (changed in 149e3d138, HEL-1960, 2026-12-03), while the base
  lockfile's root entry still says `ISC`. Any npm install at the root rewrites that field.
- **Release dates (`npm view <pkg> time`):** glob 14.0.6 2026-11-12, 14.0.7 2026-11-29; minimatch 11.0.8
  2026-11-11, 11.0.9 2026-11-16, 11.0.10 2026-11-30; brace-expansion 5.0.13 2026-11-11, 5.1.0 2026-11-23, 5.1.2
  2026-11-30; test-exclude 7.0.2 2026-02-22. The cutoff admits exactly the four target versions.
  - The cutoff is stricter than "two weeks before today" (2026-11-20), and deliberately so. A 2026-11-20 cutoff
    would admit minimatch 11.0.9, a minimatch bump that HEL-1910 defers. The design's label for the cutoff,
    "HEL-1910's two-week age rule", is slightly imprecise but harmless.
- **Advisories** (`gh api '/advisories?ecosystem=npm&affects=<pkg>'`):
  - glob 14.0.6 is outside every glob range (GHSA-c6wh `<=14.0.5`, GHSA-qxr8 `<=14.0.5`, GHSA-3g3m, GHSA-5j98).
  - minimatch 11.0.8 carries only GHSA-3924, which is low.
  - brace-expansion 5.0.13 is outside every brace-expansion range; the newest moderate range ends at `<5.0.12`.
  - The root hoisted copies (minimatch 3.1.5, brace-expansion 2.1.8) are unchanged and remain outside their ranges.
  - These match the design's Context bullets.
- **Compatibility** (packed tarballs in `skeptic-pack/`, not executed):
  - test-exclude 7.0.2 index.js:4-5 does `const { glob } = require('glob')` and
    `const { minimatch } = require('minimatch')`, then calls `.sync(...)` (line 115) and `await glob(...)` (line 128).
  - glob 14.0.6's commonjs/index.js:50 exports `glob = Object.assign(glob_, { ..., sync })`, so both calls exist.
  - minimatch 11.0.8 exports a named `minimatch`.
  - The engines are node >=18 for test-exclude, `20 || >=22` for minimatch and brace-expansion; local node is v22.
- **Caret vs exact for minimatch is sound.** HEL-1910's acceptance criterion (read via Linear) is "Every minimatch
  11.x copy in the root and frontend lockfiles is at 11.0.10 or later, lockfile-only".
  - An exact `11.0.8` pin would leave this new path at 11.0.8 and block that criterion. `^11.0.8` lets HEL-1910's
    lockfile update cover it.
  - The `--before` cutoff, not the range, is what prevents an early bump now.
  - The existing `@typescript-eslint/typescript-estree` minimatch `^11.0.1` override is a caret too, so this follows
    precedent.
- **The HEL-1910 interaction is sound.** No minimatch version is added or bumped: 11.0.8 is already hoisted in
  frontend and present in root's resolution set. The new 11.0.8 path is to be named in the PR body (Decision 1).
  HEL-1910's glob item is the one this ticket answers.
- **Tasks cover every AC:** audits (2.3), override/lockfile (1.3, 1.4), coverage (2.1, 2.2), HEL-1910 record
  (2.5 -> PR body). No scope drift.

### Verdict: REFUTE

The fix itself is correct and I reproduced it green. The REFUTE covers one predictable gap between the plan's
literal stop rule and what npm actually writes. An executor following Decision 2 as written will hit "stop: report,
do not ship" on the root lockfile.

### Change Requests

1. **Add the root lockfile's `packages[""].license` ISC -> GPL-3.0-only sync to Decision 2's expected list**
   (design.md Decision 2, root bullet; tasks.md 1.5). It is a metadata-only sync of the lockfile's root entry to the
   `package.json` licence that HEL-1960 (149e3d138) changed without re-locking. Every root `npm install` writes it.
   The current stop rule ("any change outside the `test-exclude` subtree and the glob-7-only removals ... is a stop")
   forbids it, so the plan cannot be executed as written. State that this one field is expected and is not a stop.
2. **Replace the open-ended "`fs.realpath`, `inflight`, `once`, `wrappy`, `path-is-absolute`, ..." with the exact
   removal list per lockfile**, so the stop rule cannot be read two ways:
   - root: hoisted `fs.realpath`, `inflight`, `once`, `path-is-absolute`, `wrappy`.
   - frontend: those five plus hoisted `concat-map`, and nested `test-exclude/node_modules/{glob 7.2.3, minimatch
     3.1.5, brace-expansion 1.1.22, balanced-match 1.0.2}`.
   `concat-map` and the nested `balanced-match` are minimatch-3/brace-expansion-1 dependencies. Strictly, neither is
   among the "glob-7-only" packages the current text names, and neither is mentioned at all.

### Non-blocking notes

- Calling `--before=2026-11-13` "HEL-1910's two-week age rule" undersells it. It is stricter than two weeks, by
  design, so that minimatch stays at 11.0.8. One clause saying so would stop a future reader from "correcting" the
  cutoff to 2026-11-20.
- tasks 1.3/1.4 omit `--ignore-scripts`. With `--package-lock-only` no lifecycle scripts run, so this is fine.
