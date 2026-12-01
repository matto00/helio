# files-modified (HEL-1909)

Only these three lockfiles (plus this change dir) differ from base 3c2bff186. No `package.json`, `.audit-ci.jsonc`, override or CI-workflow change.

- `package-lock.json` (root) -- glob, cross-spawn, minimatch 11.x, brace-expansion, path-scurry (below)
- `frontend/package-lock.json` -- same set
- `helio-mcp/package-lock.json` -- cross-spawn 7.0.6 -> 7.1.2 only (production dependency via @modelcontextprotocol/sdk)

## Changed packages vs base (target entries)

| Package | Root | Frontend | helio-mcp |
|---|---|---|---|
| glob | nested 14.0.4 x3 -> one hoisted 14.0.6 | 14.0.4 -> 14.0.6 | n/a |
| cross-spawn | 7.0.6 -> 7.1.2 | 7.0.6 -> 7.1.2 | 7.0.6 -> 7.1.2 |
| minimatch 11.x | typescript-estree copy 11.0.5 -> 11.0.8; glob-nested copy now 11.0.8 (was 11.0.5 x3 nested under jest packages) | hoisted 11.0.5 -> 11.0.8 | n/a |
| brace-expansion | 5.0.12 -> 5.0.13 (now nested under typescript-estree and glob); 2.1.7 -> 2.1.8 (now hoisted, serves minimatch 3.1.5 via the existing override) | 5.0.12 -> 5.0.13; 2.1.7 -> 2.1.8; 1.1.21 -> 1.1.22 | n/a |
| path-scurry | 3.0.0 -> 3.0.2 (hoisted) | 3.0.0 -> 3.0.2 | n/a |

minimatch interpretation: "every minimatch copy" is read as every 11.x copy. The 3.1.5 (root + frontend test-exclude) and 5.1.9 (frontend filelist) copies are unchanged: they are required at ^3 / ^5, outside every listed advisory range, and reaching 11.0.8 would need an override, which is forbidden.

## Non-target (collateral) changes, all layout-only or consequences of the re-resolves, no version outside the targets
Root:
- Removed nested copies under @jest/reporters, jest-config, jest-runtime: glob 14.0.4, minimatch 11.0.5, lru-cache 11.5.3, path-scurry 3.0.0 (x3 each); replaced by hoisted glob 14.0.6, path-scurry 3.0.2 and `path-scurry/node_modules/lru-cache` 11.5.3 (the cc62a4d38 hoist/dedupe; minimatch 11.0.5 -> 11.0.8 inside glob was the accepted side effect).
- balanced-match layout flip, same two versions: hoisted 1.0.2 -> 4.0.4, `brace-expansion/node_modules/balanced-match` 4.0.4 -> 1.0.2 (follows brace-expansion 2.1.8 becoming the hoisted copy).
Frontend:
- balanced-match layout flip, same versions: hoisted 1.0.2 -> 4.0.4; nested 4.0.4 under minimatch removed; new nested 1.0.2 under filelist and test-exclude.
helio-mcp: none.
Each resolve step was diffed against the previous lockfile state: cross-spawn step touched only cross-spawn (x3); minimatch step only minimatch plus the frontend nested balanced-match; brace-expansion step only brace-expansion/balanced-match layout; path-scurry step only path-scurry (x2). minimatch 3.1.5/5.1.9 untouched. Method note: glob (root), minimatch (frontend) and brace-expansion/path-scurry are transitive, so `npm update <pkg>` was a no-op there; the lockfile entry was deleted and `npm install --package-lock-only --before=<cutoff>` re-resolved it (cutoffs 2026-11-13 for glob, 2026-11-12 for minimatch/brace-expansion, 2026-11-29T04:25:00Z for path-scurry).

## Audit evidence (committed in evidence/)
Base 3c2bff186 (`audit-red2-*`, plus the earlier `audit-red-*` glob-only runs): root, frontend, helio-mcp audit-ci exit 1 (glob GHSA-qxr8 / cross-spawn GHSA-ghv9); helio-mcp prod-only exit 1; root and frontend prod-only exit 0.
After (`audit-green-*`): all six steps exit 0, no allowlist entry.

## Gate results (all exit 0)
- `npm ci` root, frontend, helio-mcp; `npm ls` clean (`npm-ls-*.txt`: glob 14.0.6 + test-exclude 7.2.3, cross-spawn 7.1.2, minimatch 11.0.8 / 3.1.5 / 5.1.9, brace-expansion 5.0.13 / 2.1.8 / 1.1.22, path-scurry 3.0.2).
- frontend: `npm run build` (includes PWA/workbox-build, 53 precache entries, sw.js generated), `npm run lint`, `npm run typecheck`, `npm test` (952 suites, 11091 tests).
- helio-mcp: `npm run typecheck`, `npm run build` (output gitignored, not committed).
- root `npx jest --maxWorkers=3`: 85 suites, 856 tests.
- `git diff --stat` vs base: only the three lockfiles and the change dir.

## Repo-only advisories this change fixes (not in the global DB; no audit transcript shows them)
- GHSA-6jwq-xf8q-xcwh brace-expansion (high; <1.1.22, >=2.0.0 <2.1.8, >=4.0.0 <5.0.13): 5.0.12 -> 5.0.13, 2.1.7 -> 2.1.8, 1.1.21 -> 1.1.22.
- GHSA-86h8-372j-hxmj path-scurry (low; <=3.0.1): 3.0.0 -> 3.0.2.
- GHSA-cf2h-pxjq-68xw (11.0.0-11.0.6), GHSA-c859-jr93-m5j4 (7.4.0-11.0.7), GHSA-hqmv-qgp3-jx75 (11.0.3-11.0.7) minimatch: every 11.x copy 11.0.5 -> 11.0.8.
- GHSA-w3gc-668g-rf8f cross-spawn (high; >=7.0.0 <7.1.1): 7.0.6 -> 7.1.2 (avoids 7.1.0).
- GHSA-c6wh-w8c3-cv3g glob (low; <=14.0.5): 14.0.4 -> 14.0.6 (but see open below).

## Advisories still open (owner choice)
- GHSA-3924-r96c-gp9w minimatch (low; 11.0.6-11.0.9): 11.0.8 is in range, fixed only in 11.0.10.
- GHSA-c6wh-w8c3-cv3g glob (low): its literal range also covers test-exclude's glob 7.2.3, which stays.
No new repo-only advisory found by me (not independently re-scanned beyond the ones named in the ruling).
