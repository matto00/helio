## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD 4e09deea34eb4b3b09b7281997a50ab5f6c91540 against base a0e7e124df8e54560bcf19774605bf895de66bfa (equal to
`origin/main` after a fresh fetch). I ran everything below myself.

### What I verified (with evidence)

| Acceptance criterion | Evidence | Met |
| --- | --- | --- |
| Lockfile resolves Vite to a patched version | `npm ls` after a clean install: vite 8.1.7 and rolldown 1.1.8, one copy of each. The advisory range is `>=8.0.0 <8.1.7` | yes |
| Security audits pass, no new allowlist entry | Frontend `audit-ci` on the base: exit 1, GHSA-p4f5-76q4-ffq7 only. All six `ci.yml` audit commands at head: exit 0. No `.audit-ci.jsonc` is in the diff | yes |
| No unrelated dependency changes | My own comparison script: 975 entries before and after, none added or removed, 19 changed (the `<root>` mirror and the 18 packages in design.md, all `dev`). All 15 bindings remain. The manifest changes one line | yes |
| Frontend builds; dev server starts and proxies | Build exit 0. Through port 7605, `/health` returns the backend's 200, and `/api/auth/me` and `/api/dashboards` return its 401 JSON. `/` and `/login` render in headless Chromium; the only console error is the expected signed-out 401 | yes |
| Clean `npm ci` succeeds | exit 0 in `frontend/` and at the root, 0 vulnerabilities | yes |

Other checks:

- **Supply chain.** For all 18 packages, `integrity` and `resolved` equal the registry's values. Old and new versions have the
  GitHub Actions publisher and the same SLSA repository and workflow. The new versions have no install scripts or
  deprecations. The one provenance change is rolldown's ref, `main` to `v1.1`, as design.md records. `npm audit signatures`:
  884 signatures and 171 attestations verified.
- **Build output.** I built the base in a separate worktree (vite 8.1.6, rolldown 1.1.5). `diff -r` against the head build
  reports no difference across 80 files, so the production site does not change.
- **Gates.** `lint`, `format:check` and `typecheck` exit 0. Root `npm test`: 1377 and 12810 passed, 0 failed.
  `npm run e2e:prod-build` (keyless backend, lane database, 2 workers): 6 passed.
- **Not run.** The backend suite (no backend files changed) and a design review (no UI change).

### Verdict: CONFIRM

### Non-blocking notes

- The CI `security` job itself has not run on this commit; I ran its six audit commands only, not its other steps.
- In my scratch base worktree, the root `npm ci --ignore-scripts` stalled for over 11 minutes and then ended by itself. I
  discarded its output, so the cause and exit status are unknown. The branch does not change the root lockfile, and the same
  install in the lane worktree took 2 s.
- While it was stalled I tried to stop that process by exact PID. The guard hook refused, because the command also looked up
  a parent PID. I did not retry. The process has ended, the scratch worktree is removed and the servers are stopped.
