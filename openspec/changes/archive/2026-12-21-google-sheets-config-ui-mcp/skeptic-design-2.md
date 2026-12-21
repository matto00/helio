## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed: the uncommitted planning artifacts in `openspec/changes/google-sheets-config-ui-mcp/` on HEAD
`5fc21aba1b77fa1039da34d3aae47baf56456c35`. I treated design.md, the driver brief and the round-1 report
(`skeptic-design-1.md`) as claims, and checked each against the tree.

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` printed `READY ... branch=feature/google-sheets-config-ui-mcp/hel-514`.
- **Round-1 CR1 (landing) is resolved.** D12 moves the target to `/home?googleSheets=<status>`.
  - `/home` is an SPA route under `ProtectedRoute` > `AppShell` (`AppRoutes.tsx:124-130`).
  - `ProtectedRoute` redirects a signed-out visitor with `state={{ from: location }}` (search included).
  - `PublicOnlyRoute` returns to `returnPathFromState(location.state)`.
  - `HomePage` navigates only on a user click (`:121`).
  - The `google-sheets-oauth-grant` MODIFIED delta keeps every other scenario of "User-bound callback". I diffed it
    against the main spec: only the target wording and one new scenario differ.
  - The three backend specs that pin `Location` exist: `GoogleSheetsOAuthCallbackSpec:28`,
    `GoogleSheetsOAuthIdentitySpec:14,50` and `GoogleSheetsRedirectUriSpec:68`.
  - The status list in D6 matches every string `GoogleSheetsGrantService` and the route emit.
- **Round-1 CR3 (InlineConnectorSetup) is resolved.** `brandForDraft` is in place, both callers are named, and a
  spec scenario says "Proposal review keeps today's behaviour".
- **Round-1 CR4 (preview) is resolved.** `BRAND_FORMS[brandId].ownsFooter` suppresses the "Preview schema" footer.
  Today that footer is a kind-exclusion chain (`AddSourceModal.tsx:103-125`). No id check is used.
- **Round-1 CR5 (fetchError after create) is resolved** in D5 and its spec scenario: no second Create is offered.
- **Round-1 CR7 is resolved.** The MODIFIED requirement names ("Declarative brand entries", "GET
  /api/connector-brands returns the brands") match the main spec exactly. The HEL-527 overlap list now includes the
  schema and the main spec. HEL-527 is still at `a9b8a1bff`.
- **Round-1 CR8 is resolved.** The envelope is `{source, inferredSchema?, fetchError?}`
  (`DataSourceRequestModels.scala:53-58`). D8 now states the no-secret guarantee as it actually holds:
  `RestTokenRedaction` is used at `RestRequestComposer.scala:87` and `RestRequestIssuer.scala:138`, and a test
  plants a sentinel.
- **Round-1 CR9 is resolved.** The spec filters by derived brand, with a three-connector scenario.
- **Round-1 CR6 is partly resolved.**
  - The create and PATCH sites are correct: `ConnectorEntityService.scala:91` stores the raw config, and
    `:120-124` carries only `existingImplicit`.
  - The completion half is not resolved. See CR2.
- **Round-1 CR2 is not resolved.** D6 now names a mechanism, but against the wrong host. See CR1.
- **Backend facts I confirmed:**
  - `GoogleSheetsConnectorRules.validate` rejects a credential on `oauth2`, and the create path allows an empty
    credential for `oauth2` (`ConnectorEntityService.scala:70`). So D3/D5's credential-less Sheets connector
    creation is valid.
  - Start answers `503` when the origin is unset or `service.start` fails. Status `GET` is not refused for a
    token caller; only start is.
- **File lengths:** `sourcesSlice.ts` 300, `AddSourceModal.tsx` 313, `App.tsx` 390 (close to the limit if the
  return hook is mounted inline), `SourcesPage.tsx` 262.

### Verdict: REFUTE

D6's restore mechanism targets a host that is not mounted on the route of the spec's headline scenario. D1's
completion-path proof cannot fail for a real reason. The missing-grant signal is unspecified, and D7 contradicts
the spec.

### Change Requests

1. **D6: the App-level host does not render on `/sources`, and the redux flag is cleared there in dev.**
   - **The host is skipped there.** `App.tsx:240` renders the shell `AddSourceModal` only when
     `location.pathname !== "/sources"`. On `/sources` the modal comes from `SourcesPage.tsx:259`, which passes no
     initial props.
   - The design says "`SourcesPage` opens on the same redux flag, so the App-level host covers it". That is false.
     The spec's headline scenario ("Round trip lands where the user was ... on the Sources page") would reopen a
     blank modal on the default REST tile.
   - **Dev StrictMode clears the flag.** `SourcesPage.tsx:157-161` clears `addModalOpen` in an unmount cleanup.
     Under dev StrictMode (`main.tsx:117`), that cleanup runs at mount. `App.strictMode.test.tsx:107-110` documents
     this as the HEL-516 trap.
   - So if `openAddModalWith` is dispatched before `/sources` mounts (navigate, then dispatch), the modal is closed
     again on the dev server. That server is the one the D7 e2e runs against.
   - **`addModalInitial` leaks.** It is cleared only "on close". A page unmount that clears `addModalOpen` would
     leave stale Sheets values for the next palette-opened modal.
   - **Required:**
     - Make the initial brand and values reach the modal on every redux host. For example, have `AddSourceModal`
       read `addModalInitial` from the store itself, or have both `App.tsx` and `SourcesPage` pass it.
     - Clear `addModalInitial` in the same reducer that sets `addModalOpen` to false.
     - State how the reopen survives `SourcesPage`'s cleanup. For example, dispatch after the target route has
       mounted, or have the return hook own the open.
     - Add a StrictMode-wrapped test (`AppFixtures` supports it) of the `/sources` round trip.
     - Fix the design text and the D6 sentence.
2. **D1: the completion-path proof is unreachable, so its mutant proves nothing.**
   - `ConnectorCompletionService` never handles a stored brand.
   - `createOrRemintPending` gets a shape built in `ConnectorCompletionRoutes.scala:120-124` from
     `CreatePendingConnectorRequest`, which has no brand field. It refuses `oauth2` (`:52`). `complete` does not
     rewrite `config`.
   - So the spec scenario "Brand survives completion" ("a connector with a stored brand goes through the connector
     completion path") cannot happen. The planned mutant (drop `brand` from `write` -> completion spec red) only goes
     red when the test hand-builds a branded shape, which no real path does.
   - Round 1's CR6 wording asked for this. On ground truth it was wrong.
   - **Required:**
     - Drop or reword that scenario and task 1.1's completion spec.
     - Make the load-bearing proofs these two:
       - a `ConnectorAuthShape` parse -> encode round-trip with `brand`, with the drop-from-`write` and
         drop-from-`read` mutants red;
       - the PATCH-keeps-brand route spec, with a mutant that removes the brand carry in `update` red.
     - Update task 1.3 to match.
3. **D5/D7/D8: the missing-grant signal is unspecified, and D7 contradicts the spec.**
   - `fetchError` is `Option[String]`. The only no-grant signal is the prose returned by
     `GoogleSheetsConnectorTokenSource.message` ("Google Sheets is not connected: ..."; a revoked grant has a
     different message). Neither D5's "a missing grant maps to a curated 'connect Google Sheets' message" nor D8's
     "a grant error adds a note" says how the error is recognised.
   - D7 plans a live "create with no grant (source created, `fetchError`)". But the spec says that without a grant
     "Create is not enabled", so that create cannot go through the form.
   - **Required:** name the detection.
     - One way: the tool and the form consult `GET /api/google-sheets/oauth` (allowed for token callers).
     - Another way: match a shared, test-pinned message constant.
     - Cover the revoked case.
   - **Required:** say whether D7's no-grant create runs through the API (not the form), or drop it. State whether
     the form shows the server's `fetchError` text verbatim or a mapped message for non-grant errors such as a bad
     range.

### Non-blocking notes

- `RestApiConfigBody` (`dataSourceServiceCreate.ts`) has no `parameters` field. The executor must add it, along with
  the type.
- `onCreated` takes a `sourceId: string` (`AddSourceModal.tsx:43`), not "the source" as D5 says.
- Old-rows scenario: `ConnectorAuthShape.write` always emits `defaultHeaders` and `implicit`. So a pre-HEL-822 row
  gains those keys on re-encode. Phrase the read-back assertion as parsed-shape equality plus "no `brand` key", not
  raw-string equality.
- D8 "derived brand (D2 rule, ported)": the rule needs the brand list's `oauthProvider` mapping. Say whether the tool
  fetches `/api/connector-brands` or matches `oauthProvider === "google_sheets"` directly.
- `App.tsx` is at 390 lines. Mount `useOAuthReturn` as a one-line hook call or a small component.
