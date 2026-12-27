## Skeptic Report — design gate (round 2, skeptic-design-2.md)

### What I verified (with evidence)

Reviewed at `2769a5ba2caf0b61a19dd82c74e0f735dccecd6b`, by reading code; nothing was run. `prior-reports.sh` answered `READY count=1`.

- **Pending protection (D5, D7).** `ConnectorCompletionService.complete` does no check of the shape at the bind step, and `repointPendingCredential` filters only on `credential_id IS NULL`, so the promise
  rests wholly on the PATCH rule. D5 now refuses any auth-type change on a pending Connector, on the locked row, and re-checks pendingness there. If the completion commits first, the
  locked row is no longer pending and the PATCH answers `409`. Rotation refuses pending rows. Holds, apart from the case in Change Request 1.
- **PATCH and re-key race (D5).** `rotateCredential` locks the row `FOR UPDATE`; a PATCH that re-reads it under the same lock sees the re-keyed block and origin. Status and message are now given. Holds.
- **Margin (D3).** With a margin of min(M, life/2), a token found fresh has at least M left when its life is at least 2M. `RestPagination.TotalTimeout` is 120 s, and an unpaged run read is `requestTimeout` (60 s)
  plus the retry wait allowance. The corrected sentence is right.
- **Paging and the 401 rule (D4).** `RestPagedFetch` builds pages and the probe with `withUri`, so request attributes travel along; a 401 on the probe leaves page one's result intact. Holds.
- **Connection test (D4).** `issueTest` starts its timer after `buildResolvedRequest`; the design counts the token fetch against the 15 s. Holds.
- **Redaction (D4).** `RestTokenRedaction.attach` in `composeRequest` is per auth type, so the new type must be added there; the design says so. `readReply` scrubs through it.
- **Errors (D6).** `forSource` names the source for any `isLimitError` text and `EngineSourceLoadOps` passes `isBusyError` on. The placement next to `MultiObjectMessages` fits. Holds.
- **Pending request (D7).** `CreatePendingConnectorRequest` is a typed format; the design now keeps the block raw until it is validated.
- **MCP (D7).** The denylist in `connectorSchema.ts` is by exact key (`credential`, `token`, ...), so `clientCredentials` does not collide with it. The same is true of `forbiddenUpdateFields` in `ConnectorEntityRoutes`.
- **Edit form (D8).** `EditConnectorModal` sends the whole stored config when headers change, which D5's "must equal the stored one" allows.
- **PATCH with a config that has no `authType` key.** Not decided; see Change Request 1.

### Stated selection criterion

"It holds a secret, so it must not inherit `oauth2`'s secret-free rules." and "Rejected: `oauth2` plus a grant field. Every existing `== "oauth2"` check would have to be found and split, and a missed one deletes a
secret." (D1)

### Prior change requests

- skeptic-design-1.md #1, first requirement: "State in D5 that a **pending** client-credentials Connector cannot change its auth type at all, `none` included (`400`), and that this is checked on the locked row like the
  other PATCH rules. Alternatively, make the bind step refuse, on the locked row, unless the auth type, block and origin are still those the link described. Either way, correct D7's sentence so it names the rule it
  rests on." — RESOLVED (D5: "A **pending** one cannot change its auth type at all, `none` included"; "the PATCH write re-checks origin, block, auth type and pendingness on the locked row"; D7: "D5 refuses a change of
  the block, of the base-URL origin and of the auth type on a pending Connector, on the locked row").
- skeptic-design-1.md #1, second requirement: "Update the spec: "The auth type MUST NOT change into this type, nor from it to anything but `none`" needs the pending exception, with a scenario (patch a pending one to
  `none`: `400`, and the link still binds the secret to the described settings)." — RESOLVED (spec: "the auth type of a pending one MUST NOT change at all"; scenario "A pending Connector keeps what its link described").
- skeptic-design-1.md #1, third requirement: "Add the test and a mutation for it to tasks 6.2 and 6.4, including the interleaving lookup, PATCH, submit." — RESOLVED (6.2 "lookup, then PATCH to `none`, then submit on a
  pending Connector"; 6.4 "pending auth-type refusal").

The seven non-blocking notes of round 1 are taken up as well, except the one on rotation with only `credential`, which was a remark (see the notes below).

### Criterion drift

Unchanged.

### Verdict: REFUTE

### Change Requests

1. **D5: a PATCH whose `config` has no `authType` key is not decided for this type, and one of the two readings leaves the client secret bound without this design's protection.**

   D5 says the type "can change from this type to `none` only (HEL-2228 then deletes the secret in the same transaction)". `config` is replaced as a whole by a PATCH, and `authType` may be absent from it (for example
   `{"defaultHeaders": {...}}`). For such a config:

   - `ConnectorAuthShape.parse` reads the type as `none`, so an implementer comparing parsed shapes sees the one permitted change.
   - The deletion D5 relies on applies to an explicit `none` only: `ConnectorCredentialUse.namesSecretFreeKind` is false for a missing key, and the requirement "Changing the auth kind retires a secret the new kind does
     not use" in `connector-management/spec.md` says the same.

   Under that reading the row stops being of this type while the client secret stays bound, and every rule in D5 is "for this type", so none of them guards the secret from then on. That breaks AC 7. The other reading
   ("missing is not `none`, so `400`") is safe, but nothing in the design, spec or tasks tells the implementer to choose it.

   Required:
   - State in D5 what an absent (or non-string) `authType` in a PATCH `config` means when the stored type is this one: either `400`, or "keeps the stored type", as the block and `brand` do. State that only the exact
     string `none` counts as the change to `none`. The rule must hold for completed and pending Connectors.
   - Add it to the spec as a scenario, asserting that the type, block and credential are unchanged.
   - Add the test, and a mutation (treat an absent `authType` as `none`), to section 6.

### Non-blocking notes

- **D5, the locked-row re-check covers PATCH only.** `PUT .../credential` with only `credential` can lose a race to a PATCH to `none` or to a re-key; the new secret is then bound to a row its sender did not see. All the
  callers are the owner, so the risk is small, but the same comparison and `409` on the rotation of this type would close it in one line. If it is left out, the spec's "An update that loses a race" should say PATCH.
- **D5, change to `none`.** Say that the stored block is dropped then. "A PATCH whose config leaves it out keeps the stored one" would otherwise build a config that D1 refuses (a block with another `authType`).
- **Task 5.1** lists no schema for the rotation body; `schemas/sources` has none today. Document the two new optional fields in the API contract skill at least.
