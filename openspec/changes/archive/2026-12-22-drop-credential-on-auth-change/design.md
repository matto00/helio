## Context

- `ConnectorEntityService.update` (backend/src/main/scala/com/helio/services/sources/ConnectorEntityService.scala:112)
  validates the merged config and calls `ConnectorRepository.update`, which writes name/baseUrl/config/updatedAt and
  never touches `credential_id` (ConnectorRepository.scala:266).
- Every non-pending connector holds a credential row; `Connector.isPending` is `credentialId.isEmpty`. `create` stores
  an EMPTY-plaintext credential for `none` and `oauth2` connectors (ConnectorEntityService.scala:73, :103).
- `connectors.credential_id` is `ON DELETE RESTRICT`. `rotateCredential` (ConnectorRepository.scala:222, HEL-1338)
  already does insert-new -> repoint -> delete-old in one `ctx.withUserContext` transaction with a `FOR UPDATE` lock,
  and its atomicity is covered by an existing test of a failing old-credential delete.
- `oauth2` -> any other kind is already refused with 400 (`leavesOAuth`), so the reachable retiring transitions are
  `bearer|api_key -> none` and `bearer|api_key -> oauth2` (Google Sheets only).

## Goals / Non-Goals

**Goals:** retire an unused secret atomically with the PATCH; keep the connector non-pending; prove the rollback.

**Non-Goals:** `none -> bearer/api_key` with no credential (stays bound to the empty credential; rotation binds one);
pending connectors; generic OAuth2 (HEL-595); any schema or frontend change.

## Decisions

**D1. Which kinds use the stored secret.** A small pure function next to the auth-shape parsing (e.g. in
`ConnectorAuthShape` or a new `ConnectorCredentialUse` object) answers `usesStoredSecret(kind, config)`: `true` for
`bearer` and `api_key`, `false` for `none` and `oauth2`. The executor surveys every kind/authType pair PATCH can
produce (including `bigquery`/`service_account`, SQL `basic` and a config with no `authType`) against the readers
that decrypt a credential (`RestConnectorResolver`, `BigQueryConnectorDriver`, SQL drivers) and records the table in
`transitions.md` in the change dir. A kind whose reader decrypts the credential regardless of `config.authType` (e.g.
a BigQuery key) is treated as using it, so it is never retired. Retire only when old uses it AND new does not.
The function lives next to `ConnectorAuthType` and reuses its `wire` values, not a second list of kinds.

**D1a. Only an EXPLICIT new kind retires (design gate round 1, item 1).** PATCH replaces the whole config and does
not validate `authType`: a config with no `authType` reads as `none`, and an unknown value (`"Bearer"`) is stored as
is. A retire is irreversible, so it fires only when the old stored `authType` is `bearer` or `api_key` AND the merged
config's `authType` key is present and is exactly `"none"` or `"oauth2"`. A missing `authType` key or any other
value keeps the credential (today's behaviour, still undoable). No 400 is added for unknown values (contract
unchanged).

**D1b. The stored kind does not say whether a secret is bound (cycle 2, security review, verified live).** `create` refuses only an
EMPTY credential for a kind other than none/oauth2, so a connector can hold a real secret while its stored `authType` is
`none`, missing or unknown (`evidence/live-red-stored-kind.txt`: 6 of 6 survived). D1/D1a's "old kind uses the secret" test is
therefore replaced: the retire fires when the PATCH SENDS a config whose `authType` is exactly `none` or `oauth2`
(`ConnectorCredentialUse.namesSecretFreeKind`) and the credential bound on the LOCKED row holds a non-empty secret
(`ConnectorCredentialRepository.holdsSecretAction`: a boolean only, never the value; an undecryptable row counts as holding one). A
connector already bound to an empty credential (the normal none/oauth2 case), a pending one, and a PATCH that sends no config
take the plain update, so no credential row is churned. The missing/unknown NEW authType keeps the secret, unchanged from D1a.
No 400 is added.

**D2. Retire = rotate to empty, inside the update transaction.** A new repository method
(`updateRetiringCredential`, name the executor's choice) runs in ONE `ctx.withUserContext` transaction: lock the row
`FOR UPDATE` (owner-scoped), update name/baseUrl/config/updatedAt, insert an empty-plaintext credential via
`credentialRepo.insertAction` (encrypted before any DB work, as rotation does), repoint `credential_id`, delete the
old credential (`credentialRepo.deleteAction`), return the re-read row. Reusing rotation's sequence keeps the RESTRICT
order and the concurrency story identical. Rejected: nulling `credential_id` (turns the connector pending and breaks
reads); deleting after the update in a second transaction (a failure between them leaves the secret or loses it
inconsistently).

**D3. Decision point is the service.** `ConnectorEntityService.update` computes old/new usage from the stored and
merged configs (it already parses both for `leavesOAuth`) and calls the retiring method only for a retiring
transition; every other PATCH keeps calling `ConnectorRepository.update` unchanged. A pending connector (no
credential) never takes the retiring path.

**D2a.** The credential id to delete is taken from the row locked `FOR UPDATE` inside the transaction (as rotation
does), never from the service's earlier read. The empty replacement credential gets a fixed name (e.g.
`"<name> (Connector credential, auth kind changed)"`) so it can be found by name, never by value.

**D4. Rollback proof.** A repository-level test forces the transaction to fail AFTER the real old-credential delete
has run: a test `ConnectorCredentialRepository` subclass overrides `deleteAction` as
`super.deleteAction(id).andThen(DBIO.failed(...))` (the HEL-1338 specs replace the delete with `DBIO.failed`, which
never runs it, so they are a pattern to adapt, not copy). No production hook, no trigger. It asserts by row id/count: the old credential row
still exists and still decrypts to its original value (compared in-test, never printed), no extra credential row
exists, the connector's config and `credential_id` are unchanged.

**D5. Evidence hygiene.** Tests and evidence identify credentials by id and counts only; no plaintext or ciphertext is
printed. The red run is against a lane-private DB on the base commit.

**D6. Contract.** The helio-api-contract skill's connector PATCH text gains one sentence stating the rule. The
executor greps `schemas/` and `openspec/specs` for credential-on-PATCH wording and updates any found; none is expected.

## Risks / Trade-offs

- A connector switched `none -> bearer` and back keeps sending no token in between: unchanged behaviour, out of scope.
- An empty credential row per retiring PATCH is one insert; negligible.
- Overlap with PR #1554 (HEL-2216): this change touches services/persistence, not route files; the executor confirms
  and reports any overlap.

## Planner Notes

- Self-approved: retire-by-rotate-to-empty instead of NULLing `credential_id` (keeps the existing non-pending
  invariant every reader relies on). No migration.
- Driver claim corrected: `oauth2 -> bearer` is not a reachable transition (refused with 400).
