## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD a7a4c4c5db8233c2c3d0b123c5c6ecf3a57c2fe6 (change dir untracked; artifacts read from the working tree).

### What I verified (with evidence)

- **Spawn-cwd guard**: `assert-cwd.sh` -> `READY ambient=/home/matt/Development/helio/.concertino/scratch/driver branch=bug/connector-authkind-change-credential/HEL-2228`.
- **The bug is real in code**: `ConnectorRepository.update` (ConnectorRepository.scala:266-274) writes only
  name/baseUrl/config/updatedAt, never `credential_id`; `ConnectorEntityService.update` (ConnectorEntityService.scala:113-163)
  calls it with no credential handling. The live red run is still owed (task 1.1).
- **"Rotate to empty" is right, NULLing is wrong (driver question 1)**: `Connector.scala:24-28` documents that
  `isPending` is `credentialId.isEmpty` and that an `authType: "none"` connector holds a real row with an encrypted empty
  string. `create` stores an empty credential for `none`/`oauth2` (ConnectorEntityService.scala:73, :103).
  `RestConnectorResolver.resolveConnector` refuses a pending connector before anything else (RestConnectorResolver.scala:41-42).
  So NULLing `credential_id` would make the connector pending and break every read. `V93__connectors.sql:23` declares
  `credential_id ... NOT NULL ... ON DELETE RESTRICT` (`V103__pending_connectors.sql:9` drops NOT NULL for pending connectors), so the
  insert -> repoint -> delete order in D2 is required. D2 is correct.
- **Readers that decrypt regardless of authType (driver question 2)**: in `backend/src/main/scala`, the only reader of a
  *Connector's* `credentialId` is `RestConnectorResolver.storedCredentialFor` (git grep `\.credentialId`). It is
  reached only when `authType != "oauth2"` (line 54), and `RestRequestComposer.buildAuthHeaders`/`injectAuthQueryParam`
  (RestRequestComposer.scala:146-169) use the value only for `bearer`, `oauth2` and `api_key` (with a placement); for
  `none` or anything else they send nothing. `BigQueryConnectorDriver.loadKey` decrypts `BigQuerySourceConfig.credentialId`,
  a *source-level* `bigquery:<sourceId>` row, not a Connector's credential (BigQueryConnectorDriver.scala:119-123). I found
  no use of a Connector credential in the SQL driver files (`SqlConnectorDriver` and the files next to it). So D1's
  "bearer/api_key use it, none/oauth2 don't" holds for every reader that exists. Also, no other table holds an FK to a
  connector's credential row (only V93, and V165 for the grant's own credentials), so deleting it orphans nothing.
- **oauth2 -> anything is refused** (`leavesOAuth`, ConnectorEntityService.scala:140, :149-150): confirmed. The
  orchestrator's correction to the driver is right.
- **D4 rollback test is feasible (driver questions 3 and 4)**: `ConnectorCredentialRepository.deleteAction` is
  deliberately overridable (ConnectorCredentialRepository.scala:100-104). The HEL-1338 test
  (`ConnectorRepositoryRotationSpec.scala:123-138`) and `ConnectorRepositoryDeleteAtomicitySpec.scala:73-77` override it
  with `DBIO.failed(...)`, which fails *in place of* the delete. No migration or trigger is needed.
- **Encrypt-before-DB is supported**: `insertAction` encrypts eagerly and returns a composable `DBIO`
  (ConnectorCredentialRepository.scala:40-63). It is the same building block rotation uses, and it accepts an empty
  plaintext because `create` already stores one.
- **PATCH config is a full replacement, and authType is not validated**: `ConnectorEntityService.update` replaces the
  config, keeping only `implicit` and `brand` (lines 127-135). No PATCH or create check limits `authType` to the known
  values: `GoogleSheetsConnectorRules` only looks at `oauth2`, and `ConnectorHeaders.validate` only at headers. A missing
  `authType` reads as `"none"` (ConnectorAuthShape.scala read, `.getOrElse("none")`). The skill already says "PATCH
  replaces the stored config except implicit, so send the whole object" (SKILL.md:70). The frontend Edit form sends the
  whole stored config including `authType` (EditConnectorModal.tsx:64-68; `ConnectorMeta.config` returns the full JSON),
  so the UI is safe. A PAT/API client is not.
- **File length**: ConnectorRepository.scala is 377 lines today. A ~35-line retiring method takes it over 400, and task
  2.2 already plans for that.
- **Spec consistency**: the base spec's "Update non-secret fields" scenario (openspec/specs/connectors/connector-management/spec.md:34-36)
  covers name/baseUrl only, so ADDED (not MODIFIED) is acceptable. No schema in `schemas/` describes connector PATCH
  credential behaviour (git grep over schemas/ found no connector PATCH schema).
- **Overlap with PR #1554**: the planned files are the service, the repository and tests, not route files. That claim
  holds as planned.

### Verdict: REFUTE

Both revisions are small and limited to the artifacts. The design is otherwise sound and the approach (rotate to empty
in one locked transaction) is right.

### Change Requests

1. **Decide what an absent or unrecognised new `authType` means. D1, the spec delta and tasks 2.1/4.2 must state it.**
   D1 defines `usesStoredSecret` only for the four known values (`true` for bearer/api_key, `false` for none/oauth2).
   It also lists "a config with no `authType`" as something to *survey*, which leaves the decision to the executor. That
   is ambiguous, and the result can be irreversible: PATCH does not validate `authType`. So `config: {defaultHeaders:{...}}`
   with the key left out (it reads as `"none"`), or a typo such as `"Bearer"`, would be classed as a no-secret kind under
   the obvious reading `!Set("bearer","api_key").contains(new)`. The owner's secret would then be **permanently
   deleted** by a mistaken API call. Today the same call is recoverable by patching `authType` back. A competent
   implementer could read D1 either way. Required:
   - State the rule explicitly. I recommend this: retire only when the old kind is in {bearer, api_key} AND the new
     `authType` is *explicitly* one of {none, oauth2}. An absent or unrecognised new value keeps the credential (the
     non-destructive default). Refusing an unknown `authType` with a 400 is also acceptable, but it changes the
     contract and needs the skill text and a test.
   - Add a spec scenario and a task 4.2 case: a bearer connector PATCHed with a config that omits `authType` (and one
     with an unknown value) keeps its credential row (or gets the 400, whichever is chosen).
2. **Make D4's forced failure run after the real delete, and remove the "mirror HEL-1338" alternative as written.**
   The spec scenario "A failed update keeps the old credential" says "fails *after the old credential's delete has
   run*". The HEL-1338 test that D4 says to mirror overrides `deleteAction` with `DBIO.failed(...)`, so the delete
   *never runs*. It proves only that a failing delete rolls back the insert and repoint, not that a completed delete is
   rolled back. An executor following D4 literally would write a test that does not meet the spec scenario. Required:
   D4 names the mechanism. The feasible one, with no production hook, is a test `ConnectorCredentialRepository` whose
   `override def deleteAction(id) = super.deleteAction(id).andThen(DBIO.failed(new RuntimeException("simulated failure after delete")))`.
   The test then asserts by id/count that the old row still exists and decrypts to its original value (compared
   in-test, never printed), that no new credential row remains (count of the owner's rows unchanged), and that the
   connector's config and `credential_id` are unchanged. Add a separate case where the delete itself fails (the
   HEL-1338 shape) only if wanted. The production "injectable DBIO hook" option is then unnecessary and should be
   dropped from D4.

### Non-blocking notes

- D2: take the credential id to delete from the **locked** row (as `rotateCredential` does at line 248), not from the
  service's earlier `findByIdOwned` read. Then a rotation that runs between the service read and the lock retires the
  *current* secret, not a stale id; a stale id would fail the delete or leave the rotated secret behind. If the locked
  row is pending (`credentialId == None`), update the config only. Ideally, make the retire decision from the locked
  row's stored config too. If it stays in the service (D3), record the remaining race: a concurrent none->bearer PATCH
  plus a rotation can leave a secret. That direction is non-destructive and acceptable.
- D1: `ConnectorAuthType` (domain/connectors/ConnectorAuthType.scala) already lists the wire values. Put
  `usesStoredSecret` next to it, or key it on it, instead of adding a parallel string set.
- tasks 4.2: also assert that the response for a retired connector has `pending: false`. This is the visible form of
  "rotate to empty, not NULL".
- The empty credential's `credentialName`: pick one fixed name (for example "Connector credential (retired)") so the
  row can be told apart in the DB without reading its value.
