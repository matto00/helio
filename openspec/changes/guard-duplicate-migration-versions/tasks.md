## Standing Constraints

- [C1] AC2 is documented as NOT closed for human merges (owner ruling `tree-check-only`, 2026-12-06); cite CON-287 for lane merges, never re-raise it; no repo-settings/ruleset change.
- [C2] The script must run stand-alone against an arbitrary tree (`--ref <git-ref>`) so CON-287 can call it.
- [C3] Red first: commit the selftest and its red run (as `.txt` evidence) before the implementation; record a mutation run proving the selftest fails when the check is disabled.
- [C4] No `.husky/**` change; no file created or grown past ~400 lines.
- [C5] No fail-open path: list recursively, take basenames of `ls-tree` paths, fail closed on zero versioned migrations and on a git error.
- [C7] The final gate is extended by ONE round only (owner ruling `extend-final-gate`); a further REFUTE escalates, no more rounds.
- [C6] The mutation run must exercise the path the CLI subprocess and `--ref` cases execute, not only in-process calls; the module-not-found red of task 1.3 is not the proof.

### Tooling

- [x] 1.1 Read skeptic-design-1.md (Flyway 10.20.1 equality already verified there) and design.md D3/D6 amendments; no re-verification needed
- [x] 1.2 Write `scripts/check-migration-versions.selftest.mjs` (cases per design.md D6) importing the not-yet-written script
- [x] 1.3 Run it red and commit the red output as `evidence/red-selftest.txt` with the selftest
- [x] 1.4 Write `scripts/check-migration-versions.mjs` (design.md D2/D3: pure exports, working-tree default, `--ref`, fail-closed unknown ref, header documenting `--ref` needs a prior fetch)
- [x] 1.5 Add `check:migration-versions` and `check:migration-versions:selftest` to root `package.json`
- [x] 1.6 Add both steps to the `frontend` job in `.github/workflows/ci.yml` with a HEL-1996 comment stating the AC2 gap and CON-287

### Tests

- [x] 2.1 Run the selftest green and save `evidence/green-selftest.txt`
- [x] 2.2 Mutation: make `findClashes` return no clashes, run the selftest red, save `evidence/mutation-selftest.txt`, revert
- [x] 2.3 Run the check against the real tree (pass) and with `--ref 3a4d75ab3` (red on the real V153 duplicate) and save both outputs as evidence
- [x] 2.4 Run `npm run check:ci-complete-needs`, `check:precommit-ci-parity`, `lint` and `format:check` green
