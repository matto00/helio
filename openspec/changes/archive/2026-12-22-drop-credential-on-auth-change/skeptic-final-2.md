## Skeptic Report — final gate (round 2, skeptic-final-2.md)

Reviewed HEAD: ded5863953bba1e0126d90bee34a8ab67deaf8df. Review base resolved live with resolve-review-base.sh:
991907455 (= origin/main now; the branch's merge of origin/main at 6e2975fd5 is current). Spawn-cwd guard: READY.

### What I verified (with evidence)

- **Diff read in full** (`git diff 991907455...HEAD -- backend .claude openspec/specs`). Code change: `ConnectorCredentialUse.namesSecretFreeKind`
  (new authType key present and exactly `none`/`oauth2`), `ConnectorCredentialRepository.holdsSecretAction` (Boolean only; missing row
  false; undecryptable row true), `ConnectorCredentialRetirement.update` (one `withUserContext` transaction: owner-scoped `FOR UPDATE`
  lock, then on a non-empty bound secret: write config, insert empty credential, repoint, delete old, re-read; otherwise plain config
  write), and the service gate `req.config.isDefined && namesSecretFreeKind(merged)` placed after every existing 400 check
  (ConnectorEntityService.scala, update). `ConnectorRepository.toDomain` moved to the companion with no behaviour change.
- **AC1 (secret retired on a change to a no-secret kind):** traced to the retirement path above. Tests: bearer->oauth2, bearer->none,
  api_key->none, plus D1b stored none/missing/unknown with a non-empty secret -> oauth2 and -> none; each asserts the old row is gone
  (`credentialRepo.get(...) shouldBe None`), exactly one row remains, it decrypts to empty, connector not pending.
- **AC1 non-retire cases:** bearer<->api_key, same kind, rename only, missing/unknown NEW authType, empty-credential none/oauth2
  re-edit (no churn), pending connector (no credential minted), oauth2->bearer still 400 with its row intact. All tested.
- **D1b security finding (the cycle's new code):** the decision is made on the locked row's actual credential, not the stored authType.
  I checked whether this widens the blast radius to secrets something still reads: `git grep decryptForUse` shows connector credentials
  are read only by `RestConnectorResolver.storedCredentialFor`; `BigQueryConnectorDriver` and `GoogleSheetsTokenProvider` read their own
  separate rows (source-level `config.credentialId`, grant refresh rows). `ConnectorAuthShape.parse` reads a missing authType as `none`,
  and RestRequestComposer sends a credential only for bearer/api_key (oauth2 uses the grant token), so a secret under a stored
  none/missing/unknown kind was never sent; retiring it on an explicit none/oauth2 loses nothing in use. The Edit modal
  (EditConnectorModal.tsx:67-68) re-sends the stored config spread, so a UI header edit on a bearer connector keeps `bearer` and never retires.
- **AC2 / AC red-first:** commit ed3fd67c2 contains only the spec additions plus `red-run-stored-kind.txt` (7 `FAILED ***` lines) and
  `live-red-stored-kind.txt` (6/6 old rows survive at 6e2975fd5); the fix lands later in a4f00136f. Cycle-1 base red `live-red-base.txt`
  (bearer->oauth2 row survives on base) also present. Green live evidence shows old_row_count=0 for all 6.
- **AC3 (transition survey):** transitions.md lists every reachable transition incl. the D1b rows and the non-REST kinds; consistent with code.
- **AC4 (same transaction, forced failure after the delete ran):** test overrides `deleteAction` as `super.deleteAction(id).flatMap(... DBIO.failed)`,
  asserts the delete actually ran (`deletesRun == 1`), then old config/baseUrl/credential id unchanged, one credential row, decrypts to the original.
- **AC5 (no credential values in evidence):** evidence files show ids and counts only; `npm run check:no-credential-leak` exit 0 (fresh).
- **AC6 (contract):** helio-api-contract SKILL.md gains the HEL-2228 bullet (path to the archived transitions.md exists) and canonical
  `openspec/specs/connectors/connector-management/spec.md` gains the requirement with 7 scenarios matching the code. No request/response
  schema change, correctly none.
- **Fresh gate runs (mine):** `DATABASE_URL=...helio_hel2228 HELIO_TEST_JVM_XMX=2g nice -n 19 sbt -J-Xmx3g "testOnly ConnectorAuthChangeCredentialSpec
  ConnectorCredentialUseSpec ConnectorEntityRoutesSpec GoogleSheetsConnectorRoutesSpec ConnectorEntityRoutesHeadersSpec ConnectorBrandRoutesSpec"`:
  Suites 6, Tests succeeded 72, failed 0; ConnectorAuthChangeCredentialSpec's D1b and rollback tests are named in the output
  (saved whole at the main checkout's .concertino/scratch/HEL-2228/skeptic-final-2-sbt.txt). `npm run check:scala-quality`: clean, exit 0.
- **File length:** ConnectorRepository.scala 388 lines, new spec 201, new retirement class 69: all under ~400.
- **Hook bypass:** a4f00136f, ed3fd67c2 and ded586395 used --no-verify, each disclosed with the CON-313 reason; I re-ran scala-quality and
  no-credential-leak myself (pass).
- **UI:** no frontend file changed; step 4 not applicable.
- No in-tree source mutation was performed (parked item honoured).

### Verdict: CONFIRM

### Non-blocking notes
- A BigQuery source whose `config.credentialId` were hand-pointed at a connector's credential id would lose it on retire; the same is already
  true of connector delete and rotation, so this change adds no new exposure.
- PR body: say that `live-green-stored-kind.txt` and `live-green-head.txt` ran on the uncommitted fix over the red commit named in their headers
  (carried from evaluation-3).
