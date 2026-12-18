## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed HEAD `1a3b2c4459c97b7194f62723ac355a70f4694ac4` (main tip; the change dir is untracked). Artifact sha256 prefixes
at review: proposal.md `65da560fa814`, design.md `ba8c84a01fdb`, tasks.md `ff9b7b92b571`, spec.md `028a46124897`.
Spawn-cwd guard: `READY ambient=/home/matt/Development/helio branch=feature/google-sheets-source-connector/hel-504`.

Note: proposal.md's hash is byte-identical to the one round 1 recorded (`65da560f…`). The proposal was not revised.

### Round-1 change requests: addressed or reworded?

| CR | Status | Evidence |
| --- | --- | --- |
| CR1 red-first non-evidence | Addressed | design "Test strategy" adds compiling signature-only stubs first, and tasks 1.1/1.2 say so. It names a mutation for 5.3, 5.4, 5.5, 5.7 and 5.8. The stub list is incomplete (see notes), but the rule "assertion failures, not compile errors" plus "verify `Test/compile` passes" is an acceptance signal. |
| CR2 absent `values` key | Addressed | D4 adds a missing-last-segment rule, scoped to `rowShape = HeaderRow`. The spec "Empty range" scenario uses the real response shape, and 5.5 names the mutation. It fits `RestRootSelector.rows` (`RestRootSelector.scala:16-35`): `values` is a single segment on a `JsObject`. |
| CR3 dates as serials | Addressed | `dateTimeRenderOption=FORMATTED_STRING` is in D8 and in the spec requirement, and 3.3 cites it. |
| CR4 stale DataType AC | Partly addressed | The spec scenario and 5.6 now assert `inferredSchema` plus the stored `inferred_schema`. ticket.md gained a "Restated at planning" note. proposal.md is unchanged: it has no such deviation, and its "Why" still says "a source, a DataType or a pipeline input". The design's Goals still say "a source, a DataType and a pipeline input". See CR4 below. |
| CR5 D5/D7 contradiction | Addressed | D7 now states `credentialFor(connector, config: RestApiConfig)`, the resolver ctor params `tokenSource` and `sheetsBaseUrl`, guard-before-token ordering, and `composeRequest(..., sheetsBaseUrl)`. A stored `oauth2` row without the provider gets a curated `Left` with no token read. All three callers hold `config`: `RestApiConnectorDriver.scala:115-123`, `:306-313` and `:234-240`. |
| CR6 driver over 400 lines | Addressed | Task 3.6 plus the design Risks entry name the extraction, `RestEphemeralReads.scala` (`:334-391`). |

### Independent verification (beyond CR1-CR6)

- **README over ticket.** I re-checked D1/D2 against the run path. `EngineSourceLoadOps.scala:105` calls `fetchInUnit(..., Internal, ...)`.
  That reaches `fetchWithRetry` → `buildResolvedRequest` → `credentialFor` (`:287-292`, `:115-123`), or `fetchPaged` → `credentialFor`
  (`:306-313`). A resolver-level `oauth2` branch therefore covers runs, create/infer, preview (`SourceRefreshPreviewOps.scala:96`
  → `fetchExtract`), the connection test and the HEL-1638 dry run.
- **Host pinning holds.** `composeRequest` builds `Uri(joinUrl(connector.baseUrl, resolvedEndpoint))`
  (`RestRequestComposer.scala`). Plain string concatenation after a pinned `https://sheets.googleapis.com/v4` cannot move the
  authority. The bearer goes only through `buildAuthHeaders`, and the auth header wins on a name collision.
- **D3 is feasible.** `ConnectorEntityService.create:67` is the only credential gate. `update` replaces the whole `config`
  when the PATCH carries one, and keeps `existing.config` otherwise (`:116-119`). So "merged" means the effective
  name/baseUrl/config after the patch, which the helper can validate. A rename-only PATCH keeps the raw stored config,
  `oauthProvider` included.
- **D6 is feasible.** `GoogleSheetsWiring` builds `tokenProvider` from grants, credentials, `tokenClient` and `settings.clock`.
  `GoogleTokenClient.refreshImpl` sends `grant_type=refresh_token` (`GoogleTokenClient.scala:68-70`), so the redirect URI does
  not matter for refresh. Main has `GOOGLE_CLIENT_ID`/`SECRET` (`Main.scala:133-134`), `ctx` and the connector credential repo
  (`:215-217`) before the driver (`:222`).
- **D9 is feasible.** `RestResponseReads.errorText(response, code)` is called at `RestRequestIssuer.scala:138`, where
  `request` is in scope. `ConnectionTestFailure.redact(text, request)` is public. But see CR3 below on what it redacts.
- **Run-path row shaping.** `toRowsEither` callers are `:206`, `:277`, `:320`, `:377` and `SourceRefreshPreviewOps.scala:96`.
  That matches D4.
- **The config-edit path round-trips through `fromDomain`.** `SourceConfigEditService.plan` builds the edited payload from
  `RestApiConfigPayload.fromDomain(r.config)` and re-validates it through `SourceConfigValidation.rest` → `toDomain`
  (`SourceConfigEditService.scala` `plan`). `fromDomain` (`SourceConfigPayloads.scala:211-229`) and `build` (`:186-209`)
  copy each field by hand. See CR5 below.
- **The bare-`url` create builds `RestApiConfig` field by field** (`SourceService.scala:160-175`), with no `rowShape`.
- **Header cells under `UNFORMATTED_VALUE`.** Google returns a numeric cell as a JSON number, even when it is in the header
  row. A header such as `2023 | 2024` is therefore `[2023, 2024]`, not strings. See CR2 below.

### Verdict: REFUTE

CR1, CR2, CR3, CR5 and CR6 are genuinely fixed, not reworded, and the architecture is still sound. Five defects remain in
the artifacts:
- one internal contradiction in the spec;
- two ambiguities with user-visible behavioural consequences;
- one persistence gap that would silently break a Sheets source on its first config edit;
- the unaddressed half of round-1 CR4.

All five are cheap text fixes.

### Change Requests

1. **The spec contradicts itself on config edits** (spec "Sheets source creation from a range", first and last sentences).
   - Problem: the requirement opens with "`POST /api/data-sources` (and a config edit) ... SHALL take `config.parameters` ...
     The server MUST derive the request from them". The same requirement then says "Editing a Sheets source's config
     through `PATCH /api/data-sources/:id` is not re-derived in this change". D8 agrees with the second sentence ("Not
     normalised: config edits"). An implementer can read the first sentence as a MUST for edits.
   - Fix: delete "(and a config edit)" from the first sentence.

2. **Non-string header cells are unspecified, and the likely reading breaks common sheets** (spec "Header-row row shape",
   D4, 5.5).
   - Problem: the spec requires each header cell to be "a non-empty, unique string after trimming". With
     `valueRenderOption=UNFORMATTED_VALUE` (D8), a numeric header cell (`2023`, `2024`, `1`, `Q1` is fine but `2024` is
     not) arrives as a JSON number, and a TRUE/FALSE header arrives as a boolean. Under the literal spec, creating a source
     on a year-columned sheet fails with a curated header error. An implementer could instead stringify the cell. The two
     readings differ in behaviour on a very common sheet layout.
   - Fix: state the rule in the spec and D4. Recommended: a number or boolean header cell becomes its plain text form
     (`2024`, not `2024.0`; `true`), then the trim, non-empty and uniqueness rules apply. Add a 5.5 case with
     `[[2023, 2024], [1, 2]]`.

3. **The redaction scope is ambiguous and may change existing sources' error text** (D9, task 3.4; proposal "Modified
   Capabilities: None"; ticket AC "existing sources unaffected").
   - Problem: D9 says `RestResponseReads` gains "the request's credential header values (≥ 4 chars) replaced by
     `[redacted]`, as `ConnectionTestFailure` already does". `ConnectionTestFailure.secretsOf` redacts every request header
     value, each whitespace part of it, every query value (decoded and raw) and the URI user-info. It does not redact only
     credentials. Two readings follow:
     - Reuse `ConnectionTestFailure.redact` for every REST read. Every existing source's error text then loses any echoed
       query or header value of 4 or more characters (for example a `format=json` echoed in an upstream 400). That
       contradicts "Modified Capabilities: None".
     - Redact only the `Authorization`/auth value, and only for `oauth2`.
   - Fix: pin both choices.
     - Scope: all connectors, or `oauth2` only. Redacting `bearer`/`api_key` too is defensible, but then list it as a
       modified REST capability in the proposal.
     - Secret set: the auth header or auth query value and its whitespace parts, or the full `secretsOf`.
     - Add a 5.8 assertion for whichever behaviour is chosen for a non-Sheets source.

4. **Finish round-1 CR4 in the proposal and design** (proposal.md "Why" and "What Changes"; design.md "Goals").
   - Problem: proposal.md is byte-identical to round 1 (sha `65da560f…`). It still says "turn a spreadsheet range into a
     source, a DataType or a pipeline input", and it has no ticket deviation for the retired companion DataType. design.md
     Goals still says "a Sheets range becomes a source, a DataType and a pipeline input". These contradict the corrected
     spec scenario and 5.6. The restatement went into ticket.md, which is the ticket's copy, instead of the proposal
     round 1 asked for.
   - Fix: add the deviation bullet to proposal "What Changes". The criterion is met by the create envelope's
     `inferredSchema` and `data_sources.inferred_schema` (HEL-904 retired the companion row). Then replace "DataType" in the
     proposal's Why and the design's Goals.

5. **`rowShape` can be silently dropped on a config edit and on the bare-`url` create** (D4, tasks 3.1/3.2, 5.5).
   - Problem: `SourceConfigEditService.plan` rebuilds the config from `RestApiConfigPayload.fromDomain(r.config)` and then
     runs `toDomain`. Both copy each field by hand (`SourceConfigPayloads.scala:186-229`). If either misses `rowShape`, any
     config edit of a Sheets source drops it, even a `rowCap` change. The next run then returns raw arrays instead of rows,
     and every existing gate stays green. The bare-`url` create (`SourceService.scala:160-175`) also builds `RestApiConfig`
     field by field without `rowShape`. D4's list of sites names neither `fromDomain` nor this path.
   - Fix: name `RestApiConfigPayload.fromDomain`, `build` (both `toDomain` and `toDomainStored`) and the bare-`url` create
     in D4/3.1. Add 5.5 cases:
     - a stored `rowShape` survives a `PATCH` that changes only `rowCap`;
     - the stored-decode round trip keeps it.
     Give the first case a mutation: drop `rowShape` from `fromDomain`.

### Non-blocking notes

- **Stub list.** The design's stub list omits types that the group-5 specs will reference. For example: the
  `ConnectorAuthShape.oauthProvider` field, `GoogleSheetsSettings.tokenProvider`, `GoogleSheetsApi.BaseUrl`, the
  `RestRowShape` object, and `RestRootSelector.rows`' third parameter. Add them, or write 5.1 against JSON strings. The
  rule in 1.1 is enough for an executor to catch this.
- **Connector baseUrl in specs.** D3 compares the connector `baseUrl` with the constant `GoogleSheetsApi.BaseUrl`, and
  `checkCreateTimeEgress` refuses loopback. So 5.6/5.7 cannot create the stub-pointing connector through
  `POST /api/connectors`. Say that those specs insert it through `ConnectorRepository`, or give `ConnectorEntityService` the
  same injectable base the driver has.
- **Method override header.** A stored source `headers` map such as `X-HTTP-Method-Override: POST` still goes to Google
  with the bearer token. The `spreadsheets.readonly` scope makes Google refuse any write, so read-only holds. A guard
  refusing source and connector headers on `oauth2` would be cheap defence in depth.
- **Other kinds.** D3 does not say that `authType: "oauth2"` on a non-`rest_api` connector kind is refused. One clause
  would close it.
- **Edit modal.** `EditConnectorModal`/`ConnectorCredentialField` will offer "New bearer token value" rotation for an
  `oauth2` connector, which the server now refuses. There is no create UI here (HEL-514), so 4.2's label-only scope is
  acceptable, but HEL-514 should know.
- **Evidence path.** Task 1.2 writes the red run into the change dir's `evidence/`. The driver constraints forbid
  redirecting output into the change dir, so save it with Write from a scratch-side runner file.

### Gate-defect disclosure

None. No mtime-ordered evidence was used. Each claim cites a file:line on the reviewed HEAD or a sha256 of the artifacts.
