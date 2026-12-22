## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed: ticket.md, proposal.md, design.md, tasks.md, specs/{feature-flags,google-sheets-feature-flag,connector-brands}/spec.md,
the driver brief (p2216.txt) and premise-validation.md, against the tree at HEAD 81bce1272faa2d648ce0387bcb8d55b66ef457e1
(planning artifacts are untracked; no code change yet).

### What I verified (with evidence)

- **Premises that hold.** `UserTier` Free/Beta/Owner at `domain/model/model.scala:75`; tier is a stored column (promoted on login,
  `UserRepository.scala:77-107`), so loading the user gives the real tier. `AuthenticatedUser` has no tier
  (`UserAndTokenModels.scala:36`). Every Sheets read funnels through `RestConnectorResolver.oauthToken`, which calls
  `source.accessTokenFor(connector.ownerId, ...)` (`RestConnectorResolver.scala:60-70`), so the owner's-tier choice in D3 matches
  whose grant is used. `GoogleSheetsWiring.config` needs redirect URI, client id, secret and `appOrigin` (`GoogleSheetsWiring.scala:35-41`).
  `scripts/e2e-backend.sh:70` blanks `HELIO_APP_URL`; CI's e2e legs start the backend through `.github/actions/e2e-setup` ->
  `scripts/e2e-backend.sh start` and set `GOOGLE_CLIENT_ID/SECRET=placeholder` (`ci.yml:752-753`, `e2e-slow.yml:54-55`). So D9's
  single edit point for CI is real. `GOOGLE_SHEETS_REDIRECT_URI` is absent from `cd-backend.yml:105`. The callback already has an
  `unavailable` status (`GoogleSheetsOAuthRoutes.scala:87`). MCP's `create_google_sheets_data_source` calls list connectors, connector
  create, source create, then grant status (`helio-mcp/src/tools/googleSheetsSource.ts`), so D4's connector-create and source-create
  refusals do reach it. The premise correction (brands, not connector-types) is right: Sheets is a brand
  (`frontend/src/features/connectors/connectorBrands.ts:47-57`).
- **D3 (owner's tier via token-source wrap): sound in principle**, but see CR1: the token source is built in `Main.scala:226-239` and
  handed to the driver, which `ApiRoutes` receives ready-made; specs build their own (`GoogleSheetsSourceFlowSpec.scala:120-124`,
  `GoogleSheetsDriverReadSpec.scala:95`). The design never says where the wrap is constructed.
- **D4 refusal set: sound.** Refusing status while off is defensible; disconnect allowed is right. Source create refused before the
  row is written is right and covers the generic `create_rest_data_source` MCP tool on a Sheets connector too. One contradiction (CR8).
- **D2 override in both directions:** acceptable. The ticket asked only "turn off without a release", but ON is needed by D9 and
  readiness still applies; the risk is recorded. Deploy interaction is not (CR7).
- **D2 HELIO_APP_URL carve-out:** it diverges from the ticket's agent note ("a flag that is on while its setup is missing must behave
  as off and log a warning"): `HELIO_APP_URL` is one of the four things `GoogleSheetsWiring` needs. The reason (HEL-1715 forbids it
  on any e2e backend, and the hel514 specs need Sheets on) is real and prod always sets it (`cd-backend.yml:105`), so I accept the
  carve-out, but not silently (CR6).
- **D7/D8 tile handling:** server filter + fallback removal hide the tile, but removing the brand changes how existing Sheets
  connectors are classified on the client (CR4). Other `FALLBACK_CONNECTOR_BRANDS` consumers: `ConnectorsPage.tsx:251`,
  `PipelineProposalReview.tsx:86`, `CombinedProposalReview.tsx` — all use the generic `rest_api` brand only, so unaffected.
- **D7 every user payload:** `UserResponseAssembler` is constructed in four places (`ApiRoutesCoreWiring.scala:249`,
  `BetaAccessRoutes.scala:39`, `AuthService.scala:73`, `MfaService.scala:36`), so "one place" is one class with four
  construction sites (CR2).
- **D10 seam test:** `/me` bodies carry a per-run user id, email and `createdAt`, so "byte-for-byte equal to the fixture" (the HEL-2181
  pattern, which works for the static brand list) cannot work for `/me` as written. `authService.ts:46` passes the body through
  `httpClient.get<User>` with no mapper, so a test through the real fetch path is cheap (CR3).

### Verdict: REFUTE

The direction is right and most decisions are sound. These gaps would let a test-green change disagree with production, or leave
the executor to make decisions that belong in design.

### Change Requests

1. **D3/D2: say where the gated token source is constructed, and make it impossible to skip.** The driver's token source is built in
   `Main.scala:226-239` (`GoogleSheetsTokenWiring.build`), not in `ApiRoutes`, and specs build their own wiring. If the gate is added
   by wrapping at each call site, a spec that wraps its own source passes while `Main` ships ungated, and D10's mutation "drop the
   token-source gate" only removes the spec's own wrap. Revise D2/D3 and task 2.7 so the gate is built inside the one factory both
   `Main` and the specs already use (for example `GoogleSheetsTokenWiring.build` takes the resolver and a tier lookup and returns only
   the gated source). Require that `Main` passes the **same resolver instance** to that factory and to `ApiRoutes`, and that the
   route-spec refresh/scheduled-run/grantee cases go through that factory.
2. **D2/D7/tasks: the default resolver breaks existing specs, and four assembler sites must not default.** With `ApiRoutes`' default
   resolver being the config object, Sheets is off, so every existing HEL-514/HEL-2181 route spec that needs Sheets on will start
   answering 403 or missing the brand: `GoogleSheetsOAuth{Start,Callback,Identity}Spec`, `GoogleSheetsGrantConcurrencySpec`,
   `GoogleSheetsRedirectUriSpec`, `GoogleSheetsRlsSpec`, `GoogleSheetsConnectorRoutesSpec`, `GoogleSheetsSourceFlowSpec` and
   `ConnectorBrandRoutesSpec` (byte-equal to the all-brands `brands.json`). Add a task that moves these specs to an explicit Sheets-on
   resolver, and say in design that this is fixture set-up, not a weakened assertion. Otherwise the evaluator will rightly flag edited
   fixtures. Also state that `UserResponseAssembler`'s resolver parameter has **no default** at any of its four construction sites, so
   login, register, MFA verify and beta redeem cannot answer a different `features` than `/me` (for example under the e2e override).
3. **D10 seam test: make it implementable and make it reach the client's real read path.** (a) Define what the `/me` fixture holds:
   the `features` object taken from the real body, or the body with id, email and timestamps normalised. Byte-equality of a whole
   `/me` body is impossible. (b) The frontend jest test must load the fixture through the real path: `httpClient`/fetch mock ->
   `authService` -> auth thunk/slice -> `useFeature`, and the brand fixture through the real brand fetch into the picker. It must not
   inject the object into the store. (c) Correct the mutation mapping: "frontend defaults missing to `true`" is **not** caught by the
   seam fixtures, because `forTier` always emits every key. Name the dedicated missing-key unit test that catches it.
4. **D7/D8: an existing Sheets connector falls into the REST API picker while the flag is off.** `brandOfConnector`
   (`frontend/src/features/connectors/brandOfConnector.ts:29-45`) falls back to the generic brand of the kind when the connector's
   brand and `oauthProvider` are not in the list. `ConnectorSelectField.tsx:93-98` filters by that derived brand, so with
   `google_sheets` absent from the served list and the fallback, a stored OAuth Sheets connector is offered as a REST API connector.
   The comment at `ConnectorSelectField.tsx:93-94` states the opposite invariant. Picking it is refused server-side (D4.4), so the UI
   would offer an option that cannot work. Decide the behaviour, for example an `oauth2` connector whose provider has no visible brand
   lists under no brand. Add it to D7/D5 and give it a jest case.
5. **D9: resolve the "if feasible" hedge, and settle how lanes run these specs.** (a) A one-backend off-case is feasible today:
   `setUserTierForTest(userId, "owner")` exists in `e2e/support/historySeed.ts:66` and is used by several specs. The ticket's
   user-visible AC "its tile is not shown" must have at least one real-browser assertion for a flag-off user. Either set the e2e
   override to `googleSheets=owner` and move the hel514 specs to owner-tier users (a free user then covers off), or keep
   `free,beta,owner` and add the off assertion some other named way. Decide in design; a "PR says so" fallback is not acceptable.
   (b) `start-servers.sh` starts `sbt run` with the ambient environment and **reuses an already-healthy backend**, so a lane that runs
   hel514/hel2181 specs against a `start-servers.sh` backend without the override sees Sheets failures. The brief calls those a
   finding, not a flake. State the procedure: either `HELIO_FEATURE_FLAGS=... ` exported in the same command as `start-servers.sh`
   after `stop-servers.sh`, or `scripts/e2e-backend.sh lane-start`. Write it where a future lane will see it, for example the hel514
   spec header or `MISTAKES.md`.
6. **D2: keep the `HELIO_APP_URL` carve-out, but record it and warn.** Record it in design.md as a deliberate deviation from the
   ticket's "on but setup missing behaves as off" note, with the HEL-1715 reason. Require one startup `WARN` when `googleSheets`
   resolves on for any tier while `HELIO_APP_URL` is missing, so the "logs a warning" half still holds. Add a resolver/wiring test
   for it. Say it in `docs/feature-flags.md`: the tile shows, and Connect says "not available yet".
7. **D11/D12: deploy-path interactions with the override and the new variable.** `infra/deploy-backend.sh:128` uses
   `--set-env-vars`, which **replaces** all of the revision's variables, while `cd-backend.yml` uses `--update-env-vars`. Decide
   whether `deploy-backend.sh` also gets `GOOGLE_SHEETS_REDIRECT_URI`; the current env-vars skill text names both files. The how-to
   must say three things about `HELIO_FEATURE_FLAGS`: how to set it (`gcloud run services update --update-env-vars`, which creates a
   new revision), that a CD release keeps it, and that a `deploy-backend.sh` run silently wipes it. A wiped override reverts the
   flag to the config object's value.
8. **D4.2 vs D6 contradiction.** D6 says "with the flag off the answer is always `403 FEATURE_OFF`". D4.2 says the callback
   redirects `unavailable`. Make D6 exclude the callback. Also say what the callback answers with the flag off and no app origin;
   it cannot redirect. The existing `503` is fine, but state it.

### Non-blocking notes

- D7 says the features schema is "referenced from the user contract the same way `user-email-verification` is", but no user schema
  references `user-email-verification.schema.json` (`git grep` finds only its own `$id`). It is a standalone schema, so just say
  standalone. `features` is a `Map`, so `check-schema-drift` will not pair it with a case class. The parity guard is the seam test,
  not the drift check.
- Name how `FEATURE_OFF` leaves `ConnectorEntityService`/`SourceService`. `ServiceError.AuthRefused(refusal)` already renders
  `AuthErrorResponse(message, code)` (`ServiceResponse.scala:109-110`). A new `ServiceError` case is the alternative. One sentence
  saves the executor a guess.
- While the flag is off, disconnect is reachable only by API: the grant panel is hidden and status is refused. That is acceptable,
  because no prod user can hold a grant (the redirect URI was never set in prod), but say so in D4.
- `helio-mcp`'s `NO_GRANT_NOTE` (`googleSheetsSource.ts`) says "if Connect answers 'Google Sheets is not available yet'". Update it
  with the tool description in task 4.1.
- The brief asks for on/off/one-tier "through helio-mcp". MCP decides nothing, so the off-body test plus the existing success-path
  tests cover it. Say that mapping explicitly in D10, so the evaluator does not count it as a gap.
- The frontend brand list and `features` refresh only when the user payload or brand list is refetched. A beta redeem returns a fresh
  user, but the brand list may stay stale until the next fetch. Minor; no prod user changes tier mid-session in a way that matters
  for Sheets yet.
- `FeatureFlags.all` is a hand-maintained list. A flag declared but not added to `all` still refuses correctly through `isOn`, but
  is missing from `/me`, so the frontend reads it as off. A spec could assert every `FeatureFlag` val is in `all`. Optional.

### Follow-ups for triage (raise only; not filed)

- None of my own beyond the notes above.
