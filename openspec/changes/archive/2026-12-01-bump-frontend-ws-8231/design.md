## Context

`ws` appears once in `frontend/package-lock.json` (`node_modules/ws` 8.21.0, `dev: true`), required only by
`jsdom` (`ws: ^8.18.0`). Root and helio-mcp lockfiles have no `ws` entry. The `security` CI job runs six audit
steps: `npx audit-ci --config .audit-ci.jsonc` (root, frontend), `npx audit-ci --config helio-mcp/.audit-ci.jsonc
--directory helio-mcp`, and `npm audit --omit=dev --audit-level=moderate` in each of root, frontend, helio-mcp.

## Goals / Non-Goals

Goals: frontend lockfile resolves a patched ws; all six audit steps exit 0; frontend jest passes.
Non-goals: any other dependency change, any manifest/override/allowlist change, CI workflow edits.

## Decisions

1. **Target ws 8.23.1** (latest; 8.23.0 is the first fix). Lock-only via `npm update ws` in `frontend/` (or
   `npm install ws@8.23.1 --package-lock-only --no-save`-equivalent that does not touch package.json). Alternative of
   an `overrides` entry rejected: the existing `^8.18.0` range already admits the fix.
2. **Evidence shape mirrors HEL-1909**: on the unmodified base, run all six audit steps and commit their output as
   `evidence/audit-red-*.txt` (frontend audit-ci must exit non-zero citing GHSA-37g9-w4hg-h9qr; others recorded as-is)
   before the lockfile edit; after it, re-run all six and commit `evidence/audit-green-*.txt`; `npm ls ws` evidence.
   Red output is committed as `.txt` (`*.log` is gitignored).
3. **Diff guard**: `git diff` of the lockfile must show only the `node_modules/ws` entry's version/resolved/integrity.
   Any other entry npm rewrites is reverted or, if unavoidable, listed in the PR.
4. **Stop rule (HEL-1909)**: another advisory that only appears in repo data and does not fail a CI audit step is named in
   the PR; any advisory that turns one of the six steps red stops the lane and escalates.

5. **terser 5.51.4 (owner ruling 2026-12-01).** GHSA-6jpm-p5cq-9q44 (terser 5.0.0-5.51.2) is on main's red output
   too and keeps frontend audit-ci red after the ws bump. Resolve `node_modules/terser` 5.49.0 -> exactly 5.51.4 via
   `npm update terser` in `frontend/` (latest; within `^5.17.4` and `^5.16.0`). Diff guard as Decision 3, extended to the
   terser entry (its dependency block may change if 5.51.4 declares different deps; any such change is listed in the PR).
   Same red (already committed, lists both advisories), mutation (restore 5.49.0 -> audit-ci red citing GHSA-6jpm) and
   green evidence. `npm run build` in `frontend/` is run since terser minifies the production bundle.

## Risks / Trade-offs

- ws 8.22/8.23 behaviour changes affecting jsdom: mitigated by running the full frontend jest suite (3 workers).
- Registry/advisory DB drift between local runs and CI: audit outputs are timestamped in evidence; CI is the final check.

## Gate-Chain Implications Checklist

Not applicable: no `.husky/**` file or hook-invoked script is touched.
