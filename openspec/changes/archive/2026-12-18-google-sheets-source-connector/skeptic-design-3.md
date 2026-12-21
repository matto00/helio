## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed HEAD `1a3b2c4459c97b7194f62723ac355a70f4694ac4` (main tip; the change dir is untracked). Artifact sha256 at review:
proposal.md `2f27ad8dbf45…`, design.md `072375fa0a4b…`, tasks.md `4da22fa028e7…`, specs/google-sheets-source/spec.md
`31a6adac6629…`, ticket.md `29fad1874122…`. All four planning artifacts differ from the hashes round 2 recorded, so each
one was edited. Spawn-cwd guard: `READY ambient=/home/matt/Development/helio branch=feature/google-sheets-source-connector/hel-504`.

### Round-2 change requests: addressed or reworded?

| CR | Status | Evidence |
| --- | --- | --- |
| CR1: spec contradicts itself on config edits | Addressed | The requirement "Sheets source creation from a range" now opens with "`POST /api/data-sources` for a `rest_api` source whose Connector is a Sheets Connector". The words "(and a config edit)" are gone. The non-re-derivation sentence is unchanged, and D8 "Not normalised: config edits" agrees with it. The "config-edit `fetchError`" in the token requirement is about the read an edit triggers, not about re-derivation, so it does not conflict. |
| CR2: non-string header cells | Addressed | The spec "Header-row row shape" requirement says a number or boolean is used as its plain text (`2024` → `"2024"`, `true` → `"true"`) and that `null`, an object or an array is invalid. It has a new scenario "Numeric header cells" with `[[2023,2024],[1,2]]`. D4 states the same rule, and 5.5 lists the case. |
| CR3: redaction scope ambiguous | Addressed | D9 pins both choices. The scope is `oauth2` connectors only, and the secret set is the access token only ("header and query values are not"). It states that `ConnectionTestFailure.redact` is not reused for general reads, and 5.8 adds "a bearer connector's error text is byte-identical to before". The spec "Token redaction" says "Error text of every other connector is unchanged". That is consistent with the proposal's "Modified Capabilities: None". |
| CR4: DataType in proposal and design | Addressed | proposal.md has a new "Deviation from the ticket, stale criterion" bullet (HEL-904, `inferred_schema`, `inferredSchema`). Its "Why" now says "a source with an inferred schema, or into a pipeline input". The design Goals say "a source with a stored inferred schema and a pipeline input". I found no remaining "DataType" in proposal.md or design.md outside the deviation bullet. |
| CR5: `rowShape` dropped on edit and on the bare-url create | Addressed | D4 and task 3.1 now name `RestApiConfigPayload.fromDomain` and `toDomain` (`SourceConfigPayloads.scala` ~186-229) and the bare-url rebuild (`SourceService.scala` ~160-175). They also tell the executor to grep every other `RestApiConfig(` construction. I verified that `toDomain` and `toDomainStored` share one private `build` (`SourceConfigPayloads.scala:178-209`), so naming `toDomain` plus "type-only on stored decode" covers both. 5.5 includes "`rowShape` survives a `rowCap`-only PATCH" with the mutation "drop `rowShape` from `fromDomain`", and the spec has a matching scenario. |

Round-2 non-blocking notes taken up:
- The stub list now includes `ConnectorAuthShape.oauthProvider`, `GoogleSheetsSettings.apiBaseUrl` and `RestRowShape`.
- The connector baseUrl is a setting (`GoogleSheetsSettings.apiBaseUrl`) that is shared with the driver's `sheetsBaseUrl`.
- `oauth2` on a non-`rest_api` kind is refused in the spec.
- 4.2 offers no rotation for `oauth2`.
- The red run goes to scratch and is then copied with `cp`.

### Independent verification against the code (cold, beyond the CRs)

- **README over ticket (D1).** `domain/connectors/README.md` "Worked example: Google Sheets" puts Sheets on kind
  `rest_api`, transport `Http`, auth `OAuth2`. Its step 5 says row shaping is a REST config option applied in
  `RestRootSelector.rows`, which widens its signature. D1 and D4 follow it, and the proposal records the deviation from the
  ticket.
- **Brand entry (D2).** The brief's wording is conditional ("if the brand registry needs a backend entry for the kind to
  be creatable"). Source creation checks only kind and pendingness (`SourceService.scala` `checkConnectorKind` and
  `checkConnectorPending`) and never a brand, so leaving the entry out is consistent with the brief. The README fix in 4.3
  covers the worked example's step 1.
- **Every credential read goes through the resolver.** `git grep decryptForUse` in `backend/src/main` finds only
  `RestConnectorResolver.scala:60` for connectors (plus HEL-492's own provider). `credentialFor` is called from
  `buildResolvedRequest` (`RestApiConnectorDriver.scala:120`), `inferSchemaForResolvedConnector` (`:237`) and
  `fetchPaged` (`:310`), and all three hold `config`, so D7's `credentialFor(connector, config)` is implementable as
  stated. `composeRequest` is also called directly by `inferSchemaForConnector` (`:225`), whose only caller is the
  HEL-1638 dry run (`SourceService.scala:237`). It runs with the implicit Auto connector (NoAuth) or after
  `inferSchemaForResolvedConnector`. D7's second guard in `composeRequest` covers any future direct call.
- **The run path reaches the seam.** `fetchInUnit` → `fetchWithRetry` → `buildResolvedRequest` → `credentialFor`
  (`:277`, `:287-292`, `:115-123`). The `Internal` context resolves through `findByIdInternal`, and D5 uses
  `connector.ownerId`, so a scheduled or shared run uses the owner's grant.
- **Row-shaping call sites.** `toRowsEither` is called at `:206`, `:277`, `:320`, `:377` and in
  `SourceRefreshPreviewOps.scala:96`. `RestRootSelector.rows` (`RestRootSelector.scala:11-35`) folds over segments on a
  `JsObject`. D4's "missing LAST segment, HeaderRow only, yields zero rows" is a small, local change there.
- **Create path.** `SourceConfigValidation.rest` → `toDomain` defaults `endpoint` to `""`
  (`SourceConfigPayloads.scala:201`), so a Sheets create that carries only `connectorId` and `parameters` passes
  validation and is then normalised by D8. D8's "after it resolves the connector" is reachable: `validateRestCreate`
  already looks the connector up owner-scoped.
- **Connector service (D3).** `ConnectorEntityService.create:67` is the single credential gate (`authType != "none"`).
  `update` keeps `existing.config` when the PATCH has no config (`:116-119`), so the merged-result rule is well defined.
  `resolveHost` and `isBlocked` are injectable constructor parameters (`ConnectorEntityService.scala:31-32`), so a spec
  can point a Sheets connector at a loopback stub through the route.
- **Auth shape (D3).** `ConnectorAuthShape`'s hand-rolled `write` and `read` (`ConnectorAuthShape.scala:44-64`) know only
  `authType`, `apiKeyName`, `apiKeyPlacement`, `defaultHeaders` and `implicit`. Without 2.1, `oauthProvider` would be
  dropped. The README's "stored brand warning" names exactly this, and 5.1's mutation targets it.
- **`buildAuthHeaders`** (`RestRequestComposer.scala:136-142`) falls through to `Nil` for an unknown authType. That is
  why D5 adds the `oauth2` → Bearer case.
- **Token provider (D5, D6).** `GoogleSheetsTokenProvider.accessTokenFor(userId): Future[Either[GoogleSheetsTokenError,
  String]]`, with `NotConnected`, `ReauthorizationRequired` and `Unavailable` and a 60 s skew. `invalid_grant` removes the
  grant (`GoogleSheetsTokenProvider.scala:67-68`). That matches the claims in D5 and the spec. `GoogleSheetsWiring` builds
  it at `:52` from `GoogleSheetsSettings`, which is constructed once in `Main.scala:290`. `Main` has
  `connectorCredentialRepo` (`:214-216`) before the driver (`:222`), so D6 is buildable.
- **Redaction surfaces (D9).** Non-2xx text is built by `RestResponseReads.errorText` at `RestRequestIssuer.scala:138`.
  The issuer's other log lines carry only a limit, an exception or a host, status and redacted excerpt (the
  connection-test path through `ConnectionTestFailure`). D9's single filter point therefore covers the leak the spec
  names.
- **ACs → tasks.**
  - Create, infer and store the schema: D8 + 3.3 + 5.6.
  - Owner's token and refresh, and a missing grant giving the envelope: D5 + 2.3/2.5 + 5.3/5.6.
  - Read-only scope: D7 + a scope test + 5.4.
  - Redaction: D9 + 3.4 + 5.8.
  - Mocked Sheets API: 5.6 and 5.7 with a stub server and a stub token client.
  - Backward compatibility: `rowShape = None` is byte-identical (5.5), the bearer error text is identical (5.8), and
    `parseKind` is untouched (D1).
- **Brief items.**
  - The run path is covered: 5.7, with a mutation on `fetchInUnit`.
  - `OAuth2.implemented` flips (D10, 3.5).
  - Nothing goes into the brand, logo or tile.
  - The README is fixed (4.3).
  - The driver split is planned (3.6).
- **No placeholders.** A grep of the four artifacts for TODO, TBD and "later" found no deferred decision that blocks
  implementation. The two places that leave a choice to the executor are bounded and have an acceptance signal:
  - D9's carrier for the redaction value ("executor's choice, named in a comment"), asserted by 5.8 and its mutation;
  - D4's "grep for every other `RestApiConfig(` construction". I found only `DataSourceRepository.scala:75` (a sentinel),
    `RestSourceConnectorMigration.scala:135` (legacy migration) and the driver's ephemeral synthetic at `:347`, none of
    which is a Sheets path.

### Verdict: CONFIRM

All five round-2 change requests are fixed in substance, not reworded: each now has text in the binding artifact (spec or
design), a task, and a named test or mutation. My own cold pass against HEAD found no contradiction, no uncovered
acceptance criterion and no seam that the plan misses.

### Non-blocking notes

- **Numeric header text.** Use `BigDecimal.bigDecimal.toPlainString` (or the equivalent) so a large or exponent-form
  number does not become `"1E+3"`. Pin it with one 5.5 case.
- **Header-only range.** `[["a","b"]]` yields zero rows, so the inferred schema is empty and the header names are lost.
  The spec permits this, and HEL-518 owns the semantics. Mention it in the API contract skill so HEL-514's UI does not
  read it as a bug.
- **Previously stored `oauth2` rows without a provider.** Today they are read with no auth header (`buildAuthHeaders`
  `case _ => Nil`). After this change they fail with a curated error. No create site produces such rows today (`git grep`
  finds `"oauth2"` only in `ConnectorAuthType` and the brand schema), so this is acceptable. Say it in the PR body.
- **D6 wiring test.** `Main` itself is hard to exercise in a spec. If the shared-instance assertion needs a seam,
  extract a small factory (`Main` → provider → driver + settings) rather than assert on `Main`.
- **D3 baseUrl equality.** Compare after trimming one trailing `/`, or return a `400` that names the expected URL, so
  `https://sheets.googleapis.com/v4/` is not a confusing refusal.
- **5.5 stored decode.** Add an explicit case that a `rowShape` survives the stored-decode round trip
  (`toDomainStored`). The PATCH case covers it only indirectly.
- **Inline pipeline roots and proposals on a Sheets connector.** These are not normalised (D8, HEL-514), so they read raw
  arrays, but D7 still pins them read-only. Record this in the HEL-514 carry-over.

### Gate-defect disclosure

None. I used no mtime-ordered evidence. Every claim above cites a file:line on HEAD `1a3b2c44…` or a sha256 of the artifacts.
