## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 3c2bff1869abacb7f5837a0b5d428bef6462c961 (change dir untracked, no code yet).

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` -> `READY ambient=/home/matt/Development/helio branch=task/bump-frontend-glob-1406/HEL-1909`.
- **Lockfile premise (root):** I parsed `package-lock.json` `packages`. glob entries are
  `node_modules/@jest/reporters/node_modules/glob`, `node_modules/jest-config/node_modules/glob` and
  `node_modules/jest-runtime/node_modules/glob`, all 14.0.4, plus `test-exclude/node_modules/glob` 7.2.3. There is no hoisted
  `node_modules/glob`. This matches design Context and proposal.
- **Lockfile premise (frontend):** the hoisted `node_modules/glob` is 14.0.4 and `test-exclude/node_modules/glob` is 7.2.3.
  The packages that declare glob are @jest/reporters, jest-config and jest-runtime (^10.5.0), test-exclude (^7.1.4) and
  workbox-build (^11.0.1). This matches the design.
- **helio-mcp lockfile:** it has no glob entries, so the non-goal is correct.
- **Overrides:** root overrides `@jest/reporters|jest-config|jest-runtime: {glob: ^14.0.2}`. Frontend has the same
  overrides plus `workbox-build`. 14.0.6 satisfies `^14.0.2`, so "lockfile-only, no package.json change" holds.
- **Advisory:** `gh api /advisories/GHSA-qxr8-q827-836c` reports medium severity, `glob >= 13.0.5, <= 14.0.5`, first
  patched 14.0.6. Moderate is the audit threshold, so it fails. 14.0.6 is the first patched release, as claimed.
- **Registry:** `npm view glob time` shows 14.0.6 at 2026-11-12T12:02Z, 14.0.7 at 2026-11-29 and 15.0.0 at 2026-11-30.
  A `--before=2026-11-13` cutoff therefore selects 14.0.6 as the newest `^14.0.2` match. `npm view glob@14.0.6`
  dependencies (`minimatch ^11.0.5`, `minipass ^7.1.3`, `path-scurry ^3.0.0`) and engines are identical to the 14.0.4
  lock entries, so no transitive change is expected.
- **CI red is glob-only:** `gh run view 46574583129 --log-failed` shows that both "Frontend audit (root)" and "Frontend
  audit (frontend/)" fail only on `GHSA-qxr8-q827-836c|glob`, with exit code 1. The other failure is `ci-complete`, which
  follows from those two. A green result after the bump is therefore achievable without any other fix.
- **CI commands match tasks:** `ci.yml:541-548` runs `npx audit-ci --config .audit-ci.jsonc` at the root and in `frontend/`.
  That is exactly the command in tasks 1.1 and 1.5. Both config files exist.
- **Behavioral coverage:** frontend `build` is `vite build`, and `vite.config` imports `VitePWA` at line 41. So `npm run
  build` exercises workbox-build's glob, which covers the "PWA build" AC. Root `test` is `jest && npm --prefix frontend
  test`. Tasks 2.2 and 2.3 cover both halves.
- **AC trace:** restated AC1 (both lockfiles at exactly 14.0.6, lockfile-only) is covered by 1.2, 1.3, 2.1 and 2.4 plus
  C1. AC2 (red then green audits, no allowlist) is covered by 1.1, 1.5 and C2. AC3 (build, root and frontend tests, PWA)
  is covered by 2.2 and 2.3. AC4 (extra changes listed) is covered by 1.4, 2.5 and Decision 1's stop rule.
- **Contradictions and placeholders:** none found. Proposal, design and tasks agree on targets, scope and non-goals.
  No TODO/TBD. No API or schema surface, so no contract delta is needed. `skip_specs` precedent
  `2026-10-06-bump-sharp-ghsa-advisory` exists in the archive.

### Verdict: CONFIRM

### Non-blocking notes

1. **Root layout may change on re-resolve.** The root lock nests glob three times even though nothing else holds the
   hoisted slot. `npm update glob` may legitimately hoist these into one `node_modules/glob@14.0.6`. In that case the
   literal check in task 1.3 ("the three nested entries are 14.0.6") would not hold, even though the AC ("every path
   that was 14.0.4 resolves 14.0.6") would. If that happens, verify the AC with `npm ls glob` (task 2.1) and record the
   key reshuffle in the 1.4 delta. It is a glob-only layout change, not scope drift. Do not hand-edit the lockfile to
   force the nested shape back.
2. **The `--before` cutoff is unproven.** On a lock-only update it should affect only the re-resolved glob nodes, but
   this has not been tested. If npm errors (for example ETARGET on a locked node newer than the cutoff) or touches other
   packages, the design's stop rule applies. An acceptable fallback is the one the design itself names: an exact
   lock-only resolve to 14.0.6. A move to 14.0.7 is not acceptable.
3. **The ticket names `@jest/core` as a glob path, but this is not the case.** In both lockfiles, @jest/core declares no
   glob dependency and only reaches it through reporters. This is harmless and needs no action.
