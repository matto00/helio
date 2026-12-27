## Skeptic Report — design gate (round 3, skeptic-design-3.md)

### What I verified (with evidence)

Reviewed at `2769a5ba2caf0b61a19dd82c74e0f735dccecd6b`, by reading code. The only thing run was `openspec validate rest-connector-oauth2-client-credentials --strict`: valid.
`prior-reports.sh` answered `READY count=2`.

- **Every way to write a Connector (D5).** The callers of `ConnectorRepository.update`, `updateRetiringCredential`, `rotateCredential`, `createPending` and `repointPendingCredential` are
  `ConnectorEntityService` and `ConnectorCompletionService` only. There is no third path that could change the type, block or base URL past the D5 rules.
- **Auth type in a PATCH (D5).** For a stored type of this kind the outcomes are now exhaustive: no `config` keeps the type; absent or non-string `authType` is `400`; exactly `none` is the one change; the same type
  needs an equal block; anything else is `400`. A change into the type is `400`, so a row whose stored and new types are both different can never become one of these between check and write. The re-check condition is sufficient.
- **Pending against completion (D5, D7).** `repointPendingCredential` updates only where `credential_id IS NULL`, on the row the PATCH locks. PATCH first: the refused PATCH changed nothing that the page showed. Completion first: the PATCH finds the
  row no longer pending and answers `409`.
- **Rotation (D5).** `rotateCredential` locks the row before it writes, so the added comparison and the extra columns fit the same transaction. The secret-only case is now covered, and has a race test in 6.2.
- **Retirement on `none` (D5).** `ConnectorCredentialRetirement` decides on the locked row and deletes the old secret in the config's transaction. The design adds the block drop and the re-check to it.
- **Tokens and pages (D4).** All three driver paths (`buildResolvedRequest`, `fetchPaged`, `inferSchemaForResolvedConnector`) call `RestConnectorResolver.credentialFor`. Pages and the probe are `first.withUri(...)`, so header and attributes stay, and a
  page on another origin is refused. A deadline is started after the credential is resolved in both the paged and the unpaged run read, so the repeat must be given the remaining time, as D4 says.
- **Margin (D3).** Longest single read is 120 s paged, or 60 s plus the retry wait allowance unpaged. The stated bound (life at least twice the longest read) follows from the formula.
- **Default headers.** `authorization` is a reserved name in `ConnectorHeaders`, and the composer lets the auth header win, so a default header cannot replace the token.
- **Errors (D6).** `EngineSourceLoadOps:114` and `SourceReadRefusal` classify through `isLimitError` and `isBusyError`, as the design uses them.
- **Forms (D8).** `EditConnectorModal` sends the stored config with changed headers, which D5 accepts, and its "Replace credential" button is the place D8 changes.
- **Coverage.** Each of the eight acceptance criteria maps to a decision, a requirement and a task. No placeholders. Tasks, design, proposal and spec agree.

### Stated selection criterion

"It holds a secret, so it must not inherit `oauth2`'s secret-free rules." and "Rejected: `oauth2` plus a grant field. Every existing `== "oauth2"` check would have to be found and split, and a missed one deletes a
secret." (D1)

### Prior change requests

- skeptic-design-1.md #1, first requirement: "State in D5 that a **pending** client-credentials Connector cannot change its auth type at all, `none` included (`400`), and that this is checked on the locked row like the other PATCH
  rules. Alternatively, make the bind step refuse, on the locked row, unless the auth type, block and origin are still those the link described. Either way, correct D7's sentence so it names the rule it rests on." — RESOLVED (D5: "A
  **pending** one cannot change its auth type at all, `none` included"; "the PATCH write re-checks origin, block, auth type and pendingness on the locked row"; D7: "D5 refuses a change of the block, of the base-URL origin and of the
  auth type on a pending Connector, on the locked row").
- skeptic-design-1.md #1, second requirement: "Update the spec: "The auth type MUST NOT change into this type, nor from it to anything but `none`" needs the pending exception, with a scenario (patch a pending one to `none`: `400`, and the link still
  binds the secret to the described settings)." — RESOLVED (spec: "the auth type of a pending one MUST NOT change at all"; scenario "A pending Connector keeps what its link described").
- skeptic-design-1.md #1, third requirement: "Add the test and a mutation for it to tasks 6.2 and 6.4, including the interleaving lookup, PATCH, submit." — RESOLVED (6.2 "lookup, then PATCH to `none`, then submit on a pending Connector"; 6.4 "pending
  auth-type refusal").
- skeptic-design-2.md #1, first requirement: "State in D5 what an absent (or non-string) `authType` in a PATCH `config` means when the stored type is this one: either `400`, or "keeps the stored type", as the block and `brand` do. State that only the exact
  string `none` counts as the change to `none`. The rule must hold for completed and pending Connectors." — RESOLVED (D5: "An absent or non-string `authType` is a `400`, pending or not: it is never read as `none` and never as "keep". Only the exact string
  `none` is the change to `none`").
- skeptic-design-2.md #1, second requirement: "Add it to the spec as a scenario, asserting that the type, block and credential are unchanged." — RESOLVED (scenario "A config without an auth type is refused": "the auth type, settings and secret stay as they were").
- skeptic-design-2.md #1, third requirement: "Add the test, and a mutation (treat an absent `authType` as `none`), to section 6." — RESOLVED (6.4 lists the mutation "absent `authType` refusal", which needs a test that fails under it; 1.2 requires failing specs for all of D5).

The three non-blocking notes of round 2 are taken up as well (rotation race, block dropped on `none`, contract skill for the rotation fields).

### Criterion drift

Unchanged.

### Verdict: CONFIRM

### Non-blocking notes

- **D5, re-key write.** The re-key writes a config. Build it from the **locked** row's config with only the block replaced, not from the row read earlier: the listed comparison (type, block, base URL) does not cover `defaultHeaders`, `brand` or `implicit`, so
  a header edit that commits in between would otherwise be undone silently.
- **D5, "differs".** "If the locked row differs from the row the request was checked against" should be read as differing in the compared fields (origin or base URL, block, auth type, pendingness), not in the name or `updatedAt`.
- **D5, PATCH to `none` with another origin in the same request.** Both rules touch it. It is safe either way, because the secret is deleted in that transaction; pick one and test it.
