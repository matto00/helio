## Standing Constraints

## 1. Red first

- [x] 1.1 Create lane DB `helio_hel2228`; on the base commit prove live: a bearer connector PATCHed to oauth2 keeps its credential row (by id/count), saved verbatim as evidence (`evidence/live-red-base.txt`)
- [x] 1.2 Survey every auth-kind transition PATCH allows (kinds x authType, incl. bigquery, sql basic, missing authType); write `transitions.md` (what each leaves)
- [x] 1.3 Write the failing tests (service/route retire cases, keep cases, rollback case); commit the red run output as .txt before implementation (`evidence/red-run-base.txt`, commit 88554a738)

### Backend

- [x] 2.1 Add the pure `usesStoredSecret` rule (D1/D1a) with unit tests (`ConnectorCredentialUse`, `ConnectorCredentialUseSpec`)
- [x] 2.2 Add the transactional retiring update (D2) in `ConnectorCredentialRetirement`, delegated from `ConnectorRepository.updateRetiringCredential` (file kept under ~400 lines: 388)
- [x] 2.3 Route retiring transitions through it from `ConnectorEntityService.update` (D3); other PATCHes unchanged

### Docs

- [x] 3.1 Update `.claude/skills/helio-api-contract/SKILL.md` connector PATCH text; no schema or openspec/specs wording on credential-on-PATCH exists, so none changed

### Tests

- [x] 4.1 Rollback test: test credential repo whose deleteAction = super.deleteAction(id) then DBIO.failed (D4); the delete is counted as run; old row present and decrypts, no extra row, config unchanged (`ConnectorAuthChangeCredentialSpec`)
- [x] 4.2 Service-level test (live HTTP check in `evidence/live-green-head.txt`): bearer->oauth2 and bearer/api_key->none retire (not pending); bearer<->api_key, unchanged, missing authType and unknown authType keep (D1a); oauth2->bearer still 400; pending never gains a credential
- [x] 4.3 Mutation check: the base commit IS the "service routing reverted" mutation (4 of 9 red in `evidence/red-run-base.txt`); a second, in-tree mutation run was refused by the permission system and parked, not retried
- [x] 4.4 Full touched spec files and the connector/source backend shards green (`green-run.txt` and `green-run-wide.txt`, kept outside the repo because of their size, at `/home/matt/Development/helio/.concertino/runs/HEL-2228/evidence/openspec/changes/drop-credential-on-auth-change/evidence/`); no credential value in any output

## 5. Cycle 2: a secret held under a stored none / missing / unknown kind (security review)

- [x] 5.1 Red first: live probe (`evidence/live-red-stored-kind.txt`, 6 of 6 survive) and spec run (`evidence/red-run-stored-kind.txt`, 6 failures), committed ed3fd67c2 before the fix
- [x] 5.2 Fix (design D1b): `ConnectorCredentialUse.namesSecretFreeKind`, `ConnectorCredentialRepository.holdsSecretAction`, the retirement decided on the locked row; PATCH without a config never retires; an empty credential is not replaced
- [x] 5.3 Tests: stored none/missing/unknown x oauth2/none retire; sent config naming no kind keeps; rename-only keeps; empty none/oauth2 re-edit mints no row
- [x] 5.4 Docs: transitions.md, design.md D1b, canonical spec requirement and scenarios, SKILL.md bullet
- [x] 5.5 Live green (`evidence/live-green-stored-kind.txt`, old row count 0 in all 6) and shards green (313 tests touched specs, 1225 tests wider shard, 0 failed)
