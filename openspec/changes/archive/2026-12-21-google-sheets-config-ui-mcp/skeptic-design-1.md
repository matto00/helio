## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed: the uncommitted planning artifacts in `openspec/changes/google-sheets-config-ui-mcp/` on HEAD
`5fc21aba1b77fa1039da34d3aae47baf56456c35` (= origin/main). I treated the driver brief
(`.concertino/scratch/driver/prompts/p514.txt`) and design.md as claims and checked them against the tree.

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` printed `READY ... branch=feature/google-sheets-config-ui-mcp/hel-514`.
- **Design corrections to the driver brief hold up:**
  - "Existing override hooks": `ApiRoutes.scala:207` says "Main passes only `GOOGLE_SHEETS_REDIRECT_URI`; a spec passes
    its own token client". So a running app cannot be pointed at a mock Google. D7's correction is right.
  - D9 turns the flow on: `Main.scala:226` reads `GOOGLE_SHEETS_REDIRECT_URI`. The `cd-backend.yml` flags line has
    `HELIO_APP_URL=https://helioapp.dev` and the `GOOGLE_CLIENT_SECRET` secret but no `GOOGLE_SHEETS_REDIRECT_URI`.
    helio-env-vars `SKILL.md:34` currently says "Not set by `cd-backend.yml` ... yet: set it only after ... verification is
    done". The risk is real and the design flags it correctly as an owner decision.
- **`ConnectorBrand` / registry / auth shape:** these are as described. `ConnectorAuthShape.write` emits only the keys it
  knows. `ConnectorBrand` has no provider field. So D2's new `oauthProvider` field is a sound, generic way to map a
  brandless HEL-504-era connector to the Sheets tile.
- **Create sites:** `CreateConnectorModal.tsx:86` and `InlineConnectorSetup.tsx:86` hardcode `kind: "rest_api"`. That
  is confirmed, but see CR3: `InlineConnectorSetup` is not where the design puts it.
- **HEL-527** (`origin/feature/bigquery-service-account-connector/hel-527`, `a9b8a1bff`) has the shape the design
  describes:
  - It adds a `bigquery` kind branch in `AddSourceModal` and the footer predicate, `BigQueryForm`, `bigQuerySource.ts`,
    one line in `write.ts`, `brandIcons`, the registry and the fixture.
  - It does not touch `CreateConnectorModal`, `InlineConnectorSetup` or `ConnectorSelectField`.
  - It also edits `schemas/sources/connector-brand-response.schema.json` (`service_account` in the authTypes enum) and
    the main `openspec/specs/connector-brands/spec.md`, changing "7 brands" to "8 brands". The design's overlap list
    misses both (see CR7).
- **Leftover (b) is real:** `EditConnectorModal.tsx:133-136` always renders the `••••••••` mask, including for
  `oauth2` and `none`.
- **`AddSourceModal.tsx`** is 313 lines (`wc -l`). That is confirmed.

### Verdict: REFUTE

The return-to-where-they-were mechanism (D6) cannot work against the live tree as designed. Several other decisions
also rest on wrong readings of the code. Each item below names the evidence.

### Change Requests

1. **D6/D7: the callback landing `/?googleSheets=<status>` never reaches the SPA.**
   - `GoogleSheetsOAuthRoutes.scala:102` redirects to `origin.url(s"/?googleSheets=$statusCode")`, and the origin is
     `HELIO_APP_URL=https://helioapp.dev`.
   - `/` is the static marketing landing page, not the app. In production, `frontend/firebase.json` serves
     `dist/index.html` for `/` before the `** -> /app.html` rewrite. In dev and preview, `shellRouting.ts`
     (`shellHtmlFor`: `pathname === "/"` -> `index.html`) is wired into the Vite dev server by
     `shellRoutingPlugin.configureServer`.
   - The landing page's inline script (`frontend/index.html:44-48`) does `location.replace("/home")` for a signed-in
     user. That drops the query string.
   - Even inside the SPA, `AppRoutes.tsx:91` has `<Route path="/" element={<Navigate to="/home" replace />} />`, which
     also drops the search.
   - Result: `useOAuthReturn` in the app shell never sees `googleSheets`. D7's stub, which "points at the app's own
     `/?googleSheets=connected` (the callback's real redirect target)", would land on `/home` with no parameter.
   - **Required:** decide and document the landing path.
     - One option: change `redirectTo` to an SPA path such as `/home?googleSheets=` or a dedicated return route. This
       is a small grant-route change. The `google-sheets-oauth-grant` spec only says "redirect to the app origin with
       a status code". It needs its own spec delta, backend route-spec update and helio-api-contract update.
     - The other option: preserve the query in both the landing-page script and the SPA `/` route.
   - Add a test that proves the parameter survives the real landing. D7's e2e must hit the real callback target path,
     not a hand-picked one.
2. **D6 leaves the reopen mechanism to the executor, and the hosts differ.**
   - `AddSourceModal` has four hosts:
     - `App.tsx:240` and `SourcesPage.tsx:259` both open on the redux `sources.addModalOpen` flag.
     - `CreatePipelineModal.tsx:231` and `AddRootModal.tsx:129` use local state and pass an `onCreated` that chains
       into pipeline creation or root attachment.
   - A full-page OAuth redirect destroys the parent modal's state and that `onCreated` chain. Reopening
     `AddSourceModal` alone does not return the user to where they were.
   - **Required:** state the mechanism. For example: the redux flag, plus an initial brand and initial values passed
     to `AddSourceModal`.
   - State what "lands where they were" means for the nested hosts: restore only the Add source step, restore the
     parent modal too, or another stated rule. Put it in the spec as a scenario.
3. **D3 misplaces `InlineConnectorSetup`.** It is not inside the `ConnectorSelectField` chain.
   - It is the proposal-review inline credential form. It is rendered by `PipelineProposalReview.tsx:82` and
     `CombinedProposalReview.tsx:156` from an `UnresolvedConnectorRef` draft, and that draft has no brand.
   - **Required:** say where its brand comes from (generic `rest_api`, or something derived from the draft). List both
     callers under "callers that have no brand" next to `ConnectorsPage`. Give it a test.
4. **D4/D5 do not settle the Sheets create path, and the REST preview step does not support Sheets parameters.**
   - The Sheets brand's kind is `rest_api`, so `sourceType === "rest_api"`. `AddSourceModal.tsx:103-125` then renders
     the "Preview schema" footer, gated on `restForm.connector`.
   - `handlePreview` calls `inferFromJson`, which goes to `/api/sources/infer` and then `SourceInferTestOps.inferRest`.
     That path never runs `normalizeForConnector`. Only `validateRestCreate` does, at `SourceService.scala:140`. So a
     Sheets preview would have no endpoint, or would fail.
   - **Required:** state that the Sheets brand skips the preview step and creates directly through `createRestSource`
     with `parameters`, with its own footer and create handler. The footer predicate must exclude it by brand, not by
     kind, without a `google_sheets` id check, for example through the `BRAND_FORMS` entry.
   - Alternatively, plan the backend change that makes infer normalize Sheets parameters.
5. **A fetch error on create has already persisted the source.**
   - `CreateSourceEnvelope.envelope` returns `CreateSourceResponse(source, None, fetchError = Some(err))` after the
     insert.
   - The spec scenario "Fetch error inline ... the modal stays open" means a retry creates a duplicate source.
   - **Required:** specify the behaviour. Options: finish the create and show "Created, but the source could not be
     read: …" (as `EditSourceSettings.tsx:110` does), or keep the modal open without re-creating. Add a scenario for
     the retry.
6. **D1's mechanism claim is wrong.**
   - Create stores the client's raw config (`ConnectorEntityService.scala:91`, `withServerOwnedImplicit(configJObj, …)`).
     It never passes through `ConnectorAuthShape.encode`.
   - PATCH replaces `config` wholesale and preserves only `implicit` (`:120-124`). There is no "preserve-on-absent rule
     the shape already applies".
   - `ConnectorAuthShape.encode` actually rewrites config in `ConnectorCompletionService.scala:68` and
     `ImplicitConnectorConfig.scala:32`.
   - **Required:** name the real sites:
     - `update` must carry the existing `brand` explicitly, as it does `existingImplicit`.
     - The completion path must keep `brand` through the shape.
     - The read-back spec must cover the completion path.
   - Put the create-time `400` for an unknown or kind-mismatched brand in a spec scenario. No spec delta covers it
     today. Also decide whether a brand's `oauthProvider` must agree with `config.oauthProvider`.
7. **Spec deltas are missing for requirements this change makes false.**
   - In the main `openspec/specs/connector-brands/spec.md`:
     - "The shipped brands are generic" says exactly 7 brands, each generic.
     - "Authenticated client fetches the brands" says 200 with 7 brands.
   - Both are contradicted by a non-generic `google_sheets` brand and the new `oauthProvider` wire field.
   - **Required:** add MODIFIED requirements, not only ADDED ones, and update the brand response schema in the plan.
   - Add `connector-brand-response.schema.json` and the main `connector-brands` spec, which HEL-527 also edits, to the
     HEL-527 merge-risk list.
8. **The MCP spec/D8 reference things that do not exist.**
   - The spec requires the tool to "return the companion DataType". There is no companion DataType since HEL-904.
     `CreateSourceEnvelope` returns `source`, `inferredSchema` and `fetchError`, and `create_rest_data_source` documents
     `inferredSchema`.
   - D8 says the write-result helper applies "the credential denylist". `guarded()` (`writeResult.ts`) does not
     sanitize output. `credentialDenylist.ts` is an input-side `rejectCredentialField` used by the input schemas.
   - **Required:** reword the spec to the real envelope. State the actual no-token guarantee: what the backend
     redacts, and what the test asserts on the tool output.
9. **The spec's connector-picker rule contradicts D2.**
   - The spec says "for a generic brand ... only connectors with no brand".
   - Under D2, a HEL-504-era Sheets connector has no stored brand but derives `google_sheets` from `oauthProvider`. A
     test written from the spec would put it under the REST tile.
   - **Required:** phrase the filter by `brandOfConnector`, the derived brand.

### Non-blocking notes

- **D10(b):** `authType: "none"` connectors also show the mask with nothing behind it. Hide or replace it for every
  credential-less auth type, not only `oauth2`.
- **D9:** helio-env-vars `SKILL.md:34`'s "Not set by cd-backend.yml yet ... set it only after verification" paragraph
  must be rewritten, not just appended to. The PR body's bold warning is the only release guard, so the delivery
  escalation should say so.
- **New MCP tool:** it must fit the `mcp-tool-description-cap` requirement. Specify the name given to an auto-created
  Sheets connector, and that a second call reuses it rather than creating a duplicate.
- **Sheets source editing:** once Sheets sources can be created from the UI, `EditSourceSettings` will show a Sheets
  source's derived REST endpoint fields as editable. Leftover (a) covers the backend side. Say in the PR what a user
  sees there today.
