## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD b6cbf00bdaf5256a1fa9d919a26450d201fec7ef (planning artifacts untracked in the change dir).

### What I verified (with evidence)

Orchestrator claims, each checked against code:

1. **Pekko suppresses a raw `Content-Type` on a client request — TRUE.** pekko-http-core 1.1.0 (the version pinned at
   backend/build.sbt:273), `HttpRequestRendererFactory.scala` `renderHeaders`: `case x: RawHeader if (x.is("content-type"))
   || (x.is("content-length")) || (x.is("transfer-encoding")) => suppressionWarning(log, x, "illegal RawHeader")`. Same
   source also shows `case x: RawHeader if x.is("host") => render(x)` with `hostHeaderSeen = true`, meaning a stored
   `Host` default header **replaces** the real Host header today. Refusing `Host` (D2) is therefore load-bearing, not cosmetic.
2. **PATCH replaces the whole stored config except `implicit` — TRUE.** ConnectorEntityService.scala:110-112:
   `req.config.map(c => withServerOwnedImplicit(c.asJsObject, existingImplicit)).getOrElse(existing.config)`. GET returns
   the raw stored JSON (ConnectorEntityProtocol.scala:97 `connector.config.parseJson`), so the Edit modal can round-trip
   it. Today EditConnectorModal.tsx:43-46 sends only `{name, baseUrl}`.
3. **`ConnectorAuthShape.parse` collapses to `authType: "none"` on a non-string header value — TRUE.** ConnectorAuthShape.scala
   `read`: `obj.fields.get("defaultHeaders").map(_.convertTo[Map[String, String]])` throws DeserializationException (a
   RuntimeException) on a `JsNumber`/`JsNull`/non-object; `parse` catches RuntimeException and returns
   `ConnectorAuthShape(authType = "none")`, so the credential header is silently dropped. D4 fixes a real defect.
4. **Reserved names / Content-Type precedence / Authorization for `none`.** The list is sound and `Host` is needed (see 1).
   Refusing `Authorization` even for `authType: none` is a sound product call: a credential would otherwise sit in
   plain, non-encrypted config and be returned by `GET /api/connectors`, and an equivalent stays possible encrypted
   (`api_key` with `apiKeyName: Authorization`, placement `header`). The D3 precedence has a gap — see CR2.
5. **Live-proof plan (D8) achievability — NOT achievable as written.** The running app has no egress test seam:
   Main.scala:221-226 builds the only production `RestApiConnectorDriver` with `isBlocked = isBlockedAddress` (loopback,
   RFC1918, link-local, ULA all blocked, ContentSourceSupport.scala:94-100), and `ConnectorEntityService.checkCreateTimeEgress`
   (ConnectorEntityService.scala:182-188) refuses a `Disallowed` baseUrl at create time. So `POST /api/connectors` with
   `baseUrl: http://localhost:<stub>` is a `400` in the lane app before any header is sent. Existing e2e connector specs
   never reach a stub: every one uses an `https://*.invalid` baseUrl (git grep `baseUrl:` in e2e/). The only seam is
   test-construction: `RestApiConnectorDriverBodySpec.scala:59,80` injects `admitLocalhost`, and
   `ConnectorEntityService` takes `resolveHost`/`isBlocked` constructor params. See CR1.
6. **Surfaces.** git grep for every create/edit call site in frontend/src (non-test): `CreateConnectorModal`
   (ConnectorsPage.tsx:247, ConnectorSelectField.tsx:110), `EditConnectorModal` (ConnectorsPage.tsx:249),
   `InlineConnectorSetup.tsx:84` (create), `ConnectorCompletionPage` (completion only). HEL-2181 brand tiles
   (`connectorBrands.ts`, `SourceBrandPicker`) choose a source kind and do not create connectors. helio-mcp creates
   only via `POST /api/connectors` and `/pending`, has no update tool, and refuses `defaultHeaders` (connectorSchema.ts:39).
   Backend writers of `defaultHeaders`: only the routes; `ImplicitConnectorConfig.scala:37` writes `Map.empty`; no
   migration writes it. D6/D7's surface list is complete, and excluding InlineConnectorSetup/completion is reasonable.
7. **Tasks "Red first" group.** openspec/config.yaml says "Backend tasks first, then frontend, then tests — never
   interleave" / "Tests are their own task group at the end". A leading Red-first group breaks the letter of that rule,
   but the driver's binding C12 requires it and archived changes use the same shape (e.g.
   archive/2026-10-03-csv-upload-entity-limit/tasks.md:1 `## 1. Red first`). check-openspec-hygiene.mjs doesn't enforce
   ordering. It doesn't matter. Cosmetic only: an empty `## Standing Constraints` heading and `### Backend` /
   `### Frontend` / `### Tests` headings that each sit above a duplicate `## N.` heading.

Other ground truth:

- **D5 rests on a false premise.** ConnectionTestFailure.scala:119-139 `secretsOf` already treats *every* request header
  value (whole and each whitespace part, >= 4 chars) as a secret. A connector default header is a request header
  (RestRequestComposer `baseHeaders`), so a token pasted under Advanced and echoed back is **already** `[redacted]`.
  RestRequestIssuer's log lines (lines 248, 252-254) never print request headers. Task 2.5 ("extend redaction to
  custom-header values of 8+ chars") changes nothing, and under C12 no red test for it can be written. See CR3.
- **Source-wins merge is case-sensitive today.** RestRequestComposer `authShape.defaultHeaders ++ resolvedHeaders` is a
  plain `Map ++`, so `x-a` (connector) and `X-A` (source) are **both** sent as two RawHeaders. The spec ("a source header
  of the same name (case-insensitive) SHALL win") therefore requires a behaviour change, and no task or test covers it.
  See CR2.
- **Per-source headers already exist in the UI.** RestApiForm.tsx:101 and EditSourceSettingsRest.tsx:97 render
  `KeyValueListField label="Headers"`, and RestApiForm has a `Content type` field. The ticket's gap is
  connector-level headers, as the owner asked, so this isn't a scope problem. But proposal "Why" ("no form lets a user
  set it") is only true for the connector. The PR should say so.
- `KeyValueListField` (sources/ui/forms/KeyValueListField.tsx) has a built-in, case-**sensitive** duplicate check that
  prints "Duplicate name "X" — only the last value is used." D1 *refuses* case-insensitive duplicates, so the reused
  component would state something false on this surface. See CR4.
- The cited files and specs exist: RestApiConnectorDriverBodySpec, ConnectorEntityRoutesSpec, ConnectionTestFailureSpec,
  shared/ui/disclosureSummary.css (`disclosure-summary` + `tap-expand-44`, already used in 4 places).
- No JSON schema for the create/update connector request exists in schemas/, so no schema delta is missing.
  helio-api-contract skill and README updates are planned (5.1/5.2).

### Verdict: REFUTE

### Change Requests

1. **D8 + tasks 4.7/4.8: decide the done-when proof now. As written it can't be done without weakening the egress guard.**
   "using whatever egress test seam existing e2e connector specs use (find it)" defers a decision on a premise that is
   false. No such seam exists in the running app (Main.scala:221-226, ConnectorEntityService.scala:182-188, and every e2e
   connector uses `*.invalid`). Rewrite D8 to name the proof that is possible. Suggested shape:
   (a) the done-when proof is a backend **route-level** spec through the real HTTP routes. It builds
   `ConnectorEntityService` and `RestApiConnectorDriver` with an `isBlocked` that admits only `localhost` (the
   RestApiConnectorDriverBodySpec.scala:59 pattern), starts a Linear-style Pekko stub, then runs
   `POST /api/connectors` with `defaultHeaders`, creates a `POST /graphql` source and reads rows. Red leg: the same
   source on a connector without the header gets the stub's 400.
   (b) Playwright (4.7) proves the UI: the Advanced section in both themes and at phone width, and that create/edit
   send `config.defaultHeaders` and read it back from `GET /api/connectors`, against a `*.invalid` baseUrl. It does
   **not** claim a live read.
   (c) Drop or reword 4.8 ("live proof against the running lane app and a local stub"). If the orchestrator believes a
   running-app proof is required, that is an escalation (it needs a guard seam in Main), not something the executor
   finds. State in the proposal and PR that the end-to-end read is proven at route level and the real-Linear check is
   left to the owner.
2. **Specify the merge semantics the spec now claims, and add a task and test for each.**
   (a) The spec requires the source to win case-insensitively. Today's `Map ++` (RestRequestComposer.scala, `mergedHeaders`)
   is case-sensitive and sends both headers. Add a backend task ("merge default and source headers case-insensitively,
   source wins") and a 4.4 case (`x-a` default + `X-A` source sends only the source's value). Alternatively, weaken the
   spec sentence to match current behaviour, but pick one.
   (b) D3 leaves `Content-Type` precedence open in one case: a **source-level** `headers` entry named `Content-Type`
   (settable today via the source form's Headers list) together with a connector default `Content-Type`. Under "source
   wins", the default is dropped and Pekko then suppresses the source's raw header, so the body goes out as
   `application/json`. Under D3's literal chain, the connector default applies. State the order, for example source
   `bodyContentType` > source `Content-Type` header > connector default `Content-Type` > `application/json`, or say a
   source `Content-Type` header stays ignored as before. Add a 4.4 case for it.
3. **D5 / task 2.5: correct the premise.** `ConnectionTestFailure.secretsOf` (lines 119-139) already redacts every
   request header value of 4 or more characters, custom default headers included. Replace 2.5 with a **guard** test
   (labelled as a guard, not a red test, per C12) asserting that an echoed custom-header value comes back `[redacted]`
   in the connection-test message and excerpt. Fix D5's text so it doesn't say redaction is being extended. Leave the
   8-char threshold out, because it would weaken nothing and add nothing.
4. **D6: settle the `KeyValueListField` decision and its duplicate message.** Its built-in duplicate hint is
   case-sensitive and reads "only the last value is used". That is false here: D1 refuses case-insensitive duplicates
   with a 400. Say how the Advanced section gets the right message, for example a prop that overrides the duplicate
   rule and text, or the section's own inline validation with the component's hint turned off. Remove the
   "if source-specific, move it to shared/ui" conditional. features/connectors already imports from features/sources
   (e.g. ConnectorsPage.tsx), so either import it in place or commit to the move, not both. Add the duplicate-message
   case to 4.5.

### Non-blocking notes

- Reserved list: consider also refusing hop-by-hop names (`Upgrade`, `TE`, `Keep-Alive`, `Proxy-Connection`,
  `Trailer`, `Expect`). Pekko renders unknown RawHeaders verbatim. Not required by the ticket.
- The `Authorization` refusal message could point to the encrypted alternative (an `api_key` connector with key name
  `Authorization`), so the 400 is actionable for `authType: none` users.
- D6 Edit always sends `config`. A connector that already holds a reserved name in `defaultHeaders` (raw-API-written;
  the Risks section admits this) then can't even be **renamed**, because the PATCH 400s. Sending `config` only when the
  header list changed avoids blocking unrelated edits. The same applies to a stored numeric value (D4): Edit would
  re-send it as whatever the form coerces it to. Consider how the form shows a non-string stored entry.
- tasks.md: delete the empty `## Standing Constraints` heading and the duplicate `###`/`##` headings. Optionally say
  in 1.1 that 4.x boxes are ticked when green, so the two groups aren't read as double work.
- PR honesty, already noted in D3: the Content-Type POST leg is not red on main, because `parseBodyContentType`
  defaults to `application/json` (SourceConfigs.scala:91). The red legs are `apollo-require-preflight`, the
  case-insensitive merge, the D4 collapse and the 400s.
