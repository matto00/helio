## Standing Constraints

## 1. Red first (design "Test strategy")

- [x] 1.1 Add the signature-only stubs (compile, today's behaviour) listed in design "Test strategy"; verify `Test/compile` passes
- [x] 1.2 Write the group-5 specs; run them against the stubs; save it whole by redirect to the main checkout's `.concertino/scratch/HEL-504/red-run.txt`, `cp` it to the change dir's `evidence/red-run.txt` and commit it (assertion failures, not compile errors) before any implementation (C12)

### Backend

## 2. Connector shape and token seam

- [x] 2.1 Add `oauthProvider` to `ConnectorAuthShape` (read/write/encode); verify 5.1
- [x] 2.2 Add the Sheets connector rules (D3: create, merged update, credential rotation `400`) and refuse `oauth2` on pending-connector create; verify 5.2
- [x] 2.3 Implement `ConnectorTokenSource`, the resolver/driver ctor params and `credentialFor(connector, config)` with guard-then-token order (D5, D7); verify 5.3 and 5.4
- [x] 2.4 Implement `GoogleSheetsRequestGuard` and call it in `composeRequest`; send `oauth2` as Bearer; verify 5.4
- [x] 2.5 Implement `GoogleSheetsConnectorTokenSource` (curated messages, class-only logging); verify 5.3
- [x] 2.6 Wire one `GoogleSheetsTokenProvider` in `Main` for the driver and `GoogleSheetsWiring` via `GoogleSheetsSettings` (D6); verify 5.7's wiring test

## 3. Row shape and source normalisation

- [x] 3.1 Add `RowShape`/`rowShape` to `RestApiConfig`, `RestApiConfigPayload` (incl. `fromDomain`/`toDomain`), `PipelineProposalProtocol`, the bare-url create rebuild, every other `RestApiConfig(` copy, the edit allow-lists; write-time `400` for an unknown value and for `rowShape` + `pagination`; verify 5.5
- [x] 3.2 Add `RestRowShape.scala`; thread `rowShape` through `RestRootSelector.rows`/`toRowsEither` and every caller incl. the missing-last-segment rule (D4); verify 5.5 and the existing REST specs stay green
- [x] 3.3 Implement `GoogleSheetsSourceConfig.normalize` (D8, incl. `dateTimeRenderOption`) in `SourceService.createRest`; verify 5.6
- [x] 3.4 Redact the access token from upstream error text for `oauth2` connectors only (D9); verify 5.8
- [x] 3.5 Set `ConnectorAuthType.OAuth2.implemented = true` with the narrowed scaladoc; update `ConnectorAuthTypeSpec`
- [x] 3.6 `wc -l` every touched or new Scala file; split `RestApiConnectorDriver.scala` (ephemeral methods → `RestEphemeralReads.scala`) if over ~400, behaviour-preserving; verify the existing ephemeral specs stay green

### Frontend

## 4. Contract and docs

- [x] 4.1 Add `rowShape` to `schemas/sources/data-source.schema.json`, `patch-data-source-request.schema.json`, and REST config in `create-pipeline-request`/`pipeline-proposal` schemas; `oauth2` refusal in `create-pending-connector-request` if it enumerates; verify the schema-drift check passes
- [x] 4.2 Make the frontend connector types accept `oauth2` so a listed Sheets connector renders a label, not a crash, and the Edit modal offers no credential rotation for it (no create UI); verify typecheck and a jest case
- [x] 4.3 Document the connector shape (no connector schema exists: skill only), source creation, row shape and messages in `.claude/skills/helio-api-contract/SKILL.md`; fix `domain/connectors/README.md` (Planner Notes)

### Tests

## 5. Specs (ScalaTest; Sheets API mocked; no real Google account or token; each with its design mutation recorded red)

- [x] 5.1 `ConnectorAuthShape` round-trip incl. a legacy stored row; mutation: drop `oauthProvider` from `encode`
- [x] 5.2 Connector routes: create, refusals, baseUrl-only PATCH checked, rotation refused, update keeps provider, pending create refused; mutation: skip the baseUrl rule
- [x] 5.3 Token: Bearer is the OWNER's token (Owned and Internal), refreshed within 60 s, each token error curated, `None` source curated, unknown provider curated with no token read; mutation: use the caller
- [x] 5.4 Guard: a trailing `/` on the base URL accepted; POST, body, pagination, other base URL each refused with no request sent and no token read; mutation: drop the method check
- [x] 5.5 Row shape: short rows, extra cells, empty array, absent `values`, numeric/boolean header `[[2023,2024],[1,2]]`, duplicate/blank/null header, non-array body, `+ pagination` `400`, `rowShape` survives a `rowCap`-only PATCH and a stored read; numeric header rendered with `toPlainString` (no `1E+3`); `None` byte-identical; mutations: missing `values` keeps the `Left`; drop `rowShape` from `fromDomain`
- [x] 5.6 Create through `SourceService.createRest` (the route in `SourceRoutes.scala` is a pass-through; live `POST /api/sources` evidence is in evaluation-1.md) against a local stub Sheets server: path encoding (space, quote, `!`), query params, `inferredSchema` + stored schema, empty range, missing grant → `fetchError` with source saved, bad params `400`
- [x] 5.7 Pipeline run through a Sheets root (run harness, stub server + stub token client) returns the sheet's rows; wiring test: driver and routes share one token provider; mutation: `rowShape = None` in `fetchInUnit`
- [x] 5.8 Redaction: a `401` body echoing the token; create/preview/test/run responses and captured logs never contain it; a bearer connector's error text is byte-identical to before; mutation: remove the redaction
- [x] 5.9 Run the touched spec files in full plus `sbt testFull` in shards under the timeout; commit the verbatim green output under `evidence/`
