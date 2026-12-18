## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD b6cbf00bdaf5256a1fa9d919a26450d201fec7ef (planning artifacts untracked in the change dir).
Re-derived from the code. I did not take the round-1 report or the orchestrator's summary as fact.

### What I verified (with evidence)

Round-1 change requests, each checked against the revised artifacts and the code:

1. **CR1 (D8 proof): resolved and achievable.** D8 no longer defers to an "egress seam (find it)". It names a
   route-level spec with the driver built on the localhost-only `isBlocked` seam. Ground truth:
   `ConnectorEntityService` takes `resolveHost`/`isBlocked` constructor params (ConnectorEntityService.scala:31-32), and
   route specs build the service and routes by hand (ConnectorEntityRoutesSpec.scala:91-95). The no-`fetchOverride`
   driver with `admitLocalhost` is an existing pattern (RestApiConnectorDriverBodySpec.scala:53-54,79). Playwright is
   limited to UI and stored config against `https://*.invalid`, which create-time egress accepts as `Unresolvable`
   (ConnectorEntityService.scala:182-188). The old 4.8 running-app proof is gone. One caution for the executor, not a
   design defect: DataSourceRoutesFixtures.scala:168-174 drivers use a `fetchOverride`, which bypasses
   `composeRequest`. The done-when spec must not reuse them (D8 already says "as RestApiConnectorDriverBodySpec does").
2. **CR2(a) (case-insensitive merge): resolved.** D2a, task 2.4 and test 4.4 cover it. Today's merge is a plain
   `authShape.defaultHeaders ++ resolvedHeaders` (RestRequestComposer.scala, `mergedHeaders`), so this is a real change.
3. **CR2(b) (Content-Type precedence): the order is stated, but it contradicts the spec's "existing connectors"
   scenario and D2a's byte-for-byte claim.** See Change Request 1.
4. **CR3 (D5): resolved.** `ConnectionTestFailure.secretsOf` (ConnectionTestFailure.scala:119-140) redacts every
   request header value of 4 or more characters, whole and split on whitespace. A connector default header becomes a
   `RawHeader` in the request, so it is covered. D5 now says "no code change", and 4.5 is a labelled, mutation-checked
   GUARD test that 1.1 excludes from the red run.
5. **CR4 (D6 / KeyValueListField): resolved.** The component has a case-sensitive duplicate check and a hardcoded
   "only the last value is used" alert (KeyValueListField.tsx:33-37,85-89). D6 adds an optional
   `rowError(entry, index, entries)` that replaces that hint in the same `role="alert"` slot, with `aria-invalid` on the
   name. The component stays in place, and 4.9 guards the default path. The "move it" conditional is gone.
6. **Round-1 notes taken up:** the hop-by-hop names are in D2 and the spec. The `Authorization` message points to
   the encrypted alternative. Edit sends `config` only when the headers changed, so a rename of a legacy row is not
   blocked. EditConnectorModal.tsx:43-46 sends `{name, baseUrl}` today, and the PATCH replaces config wholesale except
   `implicit` (ConnectorEntityService.scala:110-112), so the `{...config without implicit, defaultHeaders}` shape is
   required and correct.

Other ground truth:

- `RestApiConfig.bodyContentType` is `Option[String]` (SourceConfigs.scala:61). The UI only sends it when the user
  fills it in (useRestSourceForm.ts:180-181). So D3's "source `bodyContentType` set" vs "unset" split is real, and a
  connector default `Content-Type` can apply to UI-created sources.
- `parseBodyContentType` runs on every request, GET included, inside the `composeRequest` for-comprehension
  (RestRequestComposer.scala, `parsedCt <- RestApiConfig.parseBodyContentType(...)`). This matters for Change
  Request 1.
- D4: `ConnectorAuthShape.read` calls `convertTo[Map[String, String]]`, and `parse` collapses any RuntimeException to
  `authType = "none"` (ConnectorAuthShape.scala). D4 and 4.3 fix a real defect.
- No `schemas/` file covers the connector create/update body, so no schema delta is missing. Docs tasks 5.1 and 5.2
  are planned.
- AC coverage: AC1 (Linear done-when) maps to D8 and 4.6. AC2 (existing connectors unchanged) maps to the spec
  scenario and 4.4. Each driver-brief addition maps to D1/D2/4.1, D5/4.5, D6/4.7/4.10 and 5.1. No ticket AC lacks a
  task.

### Verdict: REFUTE

One narrow change request. Everything round 1 raised is otherwise resolved.

### Change Requests

1. **D3 changes requests on existing connectors with no headers, against AC2 and the spec's own scenario. Scope the
   change or disclose it.**
   D3 makes a source-level `Content-Type` header (settable today through the source form's Headers list,
   RestApiForm.tsx / EditSourceSettingsRest.tsx) affect the request in two new ways:
   (a) A body request with no `bodyContentType` now sends that header's media type instead of `application/json`.
       Today Pekko suppresses the raw header.
   (b) "A source header `Content-Type` that does not parse is a composition `Left`." Today such a source works,
       because the header is silently dropped.
   Both happen on a connector with **no** `defaultHeaders`. So the spec scenario "Existing connectors behave the
   same … the composed request is identical to the request composed before this change", the ticket's second AC, and
   D2a's "Requests with no name collision are byte-for-byte the same as before" are all false as written. (b) is the
   real hazard. D3 does not say whether the `Left` applies only to body-carrying requests. The natural implementation
   puts the parse next to the existing `parsedCt` step, which runs for GET too. A GET source carrying a harmless but
   unparseable `Content-Type` header would then start failing every read. Pick one and write it into D3, the spec and
   4.4:
   - **(preferred)** An unparseable *source* `Content-Type` header is ignored and falls through to the next rule, as
     today. It is never a `Left`, and is only consulted when the request has a body. State (a) as a deliberate,
     disclosed behaviour change for the PR, and qualify the "Existing connectors behave the same" scenario to "with
     no `defaultHeaders` and no source `Content-Type` header". Or drop source headers from the chain, which is
     round 1's other option.
   - Or keep the `Left`, but scope it explicitly to body-carrying requests. Disclose it as a behaviour change in
     the proposal's What Changes, the spec and the PR, and qualify the scenario the same way.
   Either way, 4.4 gains a case: a GET source with an unparseable `Content-Type` header on a no-header connector still
   composes, and sends no `Content-Type`.

### Non-blocking notes

- D1 trims value whitespace before storing. The spec's "Valid headers are stored and read back" scenario doesn't
  mention trimming. Add a 4.2 case so the stored-versus-sent value is pinned.
- D6 doesn't say how a fully blank row (empty name and value) is handled: dropped on submit, or invalid and blocking
  submit. It also doesn't say whether adding then removing a blank row counts as "headers changed" for the Edit
  send-config rule. Say "blank rows are dropped, and change is compared on the normalised map".
- A legacy stored non-string header value (D4) reaches the Edit form through `connector.config` as a non-string.
  The form should coerce it with `String(...)` or skip it, not crash.
- tasks.md still has an empty `## Standing Constraints` heading.
- Every header value of 4 or more characters is redacted from connection-test messages, so a Linear error body that
  quotes `application/json` will show `[redacted]`. This is existing behaviour, worth one line in the PR so the owner
  isn't surprised during the real-Linear check.
