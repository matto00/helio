## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at b564d151748dfc544a2d449204c9c8ce9a9fe021 with the planning artifacts uncommitted.

### What I verified (with evidence)

- **Parent-range table.** Parsed both lockfiles and resolved every package that declares `semver` to the copy it uses.
  Root has 7 copies and 10 declaring parents; frontend has 7 copies and 12 declaring parents. All ranges match
  design.md. Every parent of the hoisted copy declares `^6.3.1`; the nested ones declare `^7.x` ranges that admit 7.8.6.
  No parent pins an exact version, so no override is needed. All 14 copies are `dev: true`. helio-mcp has 0.
- **Command effect.** Ran `npm update semver --package-lock-only --ignore-scripts` (npm 10.9.8, node 22.23.2) on
  scratch copies of the manifests. A full-entry comparison gave 7 of 618 changed in root and 7 of 975 in frontend:
  exactly the 14 listed entries, differing only in `version`, `resolved` and `integrity`. `package.json` is unchanged.
- **Registry.** 6.3.2 and 7.8.6 were published 2026-11-02. The `resolved` and `integrity` values the command wrote equal
  `npm view semver@<v> dist`. 7.8.6 keeps `engines.node >=10` and has no dependencies.
- **Red, then green.** Before: audit-ci exits 1 in root and frontend, naming only GHSA-rfgr-cjwv-66j6 as failing.
  After: both exit 0. helio-mcp audit-ci and all three production-only audits exit 0 before and after. No other new
  advisory appeared.
- **CI parity.** The six commands in task 2.2 match the six audit steps of the `security` job in ci.yml.
- **AC coverage.** Every acceptance criterion maps to a task (1.2-1.4, 2.1-2.4), and C1/C2 forbid an allowlist entry.
- **picomatch (read-only).** 4.0.7 is still the latest release; there is no newer version to adopt.

### Verdict: CONFIRM

### Non-blocking notes

1. The worktree has no root `node_modules`, so `npx audit-ci` in task 1.1 could fetch an unpinned copy. Run `npm ci` at
   the root and in `frontend/` on the base before the red run (CI does this too), then again after the bump (task 2.1).
2. `npm ls semver` in task 2.1 covers the two bumped trees; add one line recording that helio-mcp/package-lock.json has
   no semver entry, since the first criterion names it.
3. Task 2.2 says "all six" without spelling them out. The helio-mcp audit-ci command is
   `npx audit-ci --config helio-mcp/.audit-ci.jsonc --directory helio-mcp`, run from the root.
4. The brief's merge from main before the final gate is not in tasks.md; the orchestrator should still do it, then
   repeat the name+version comparison against the new base.
