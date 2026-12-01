## Standing Constraints

## 1. Backend (test support)

- [x] 1.1 Re-derive the in-scope harness list per design D2/D3/D4; write `harness-list.md` in this change dir
- [x] 1.2 Add `RlsTestRoleGrants` with the probe and a `grantFunctionExecute` stub (no grant, no privilege check yet);
  wire `grantAndProve` into `ApiTokenAuthSpec`
- [x] 1.3 Run `ApiTokenAuthSpec`; commit the 42501 red run as `red-phase-run.txt` in this change dir
- [x] 1.4 Implement the grant and privilege check in `grantFunctionExecute`; `ApiTokenAuthSpec` green
- [x] 1.5 Switch every app-path role of every in-scope harness (shared fixtures once) to the helper; delete raw
  `GRANT EXECUTE ... TO <test role>` lines; leave `... TO helio_privileged` lines

## 2. Spec

- [x] 2.1 Delta spec for `dashboard-editor-grant-recheck` (`200` -> `201`) already written; confirm it validates

## 3. Tests

- [x] 3.1 Add `RlsTestRoleGrantsGuardSpec` (design D5); green on the switched tree
- [x] 3.2 Mutation-prove the guard (the three D5 mutations, incl. `rls_owner`); record in `guard-mutations.txt`; revert;
  never commit a mutation
- [x] 3.3 Run every in-scope harness spec in shards; record commands, spec lists and pass counts in `harness-runs.txt`
- [x] 3.4 Run backend pre-commit gates (scalafmt / Scala quality check) on the touched files
