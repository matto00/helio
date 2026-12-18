## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed at HEAD b6cbf00bdaf5256a1fa9d919a26450d201fec7ef. The planning artifacts are untracked in the change dir.
I checked everything against the code myself. I did not take the round-1 or round-2 reports, or the orchestrator's
summary, as fact.

### What I verified (with evidence)

1. **Round 2 CR1 (D3 changed existing sources): resolved.**
   - Today `composeRequest` (RestRequestComposer.scala:33-36) runs `parseBodyContentType(config.bodyContentType)` on
     every request, GET included. That function defaults `None` to `application/json` (SourceConfigs.scala:89-98).
     A source `Content-Type` *header* is a plain `RawHeader` (lines 60-62). Pekko suppresses it (round 1 checked
     pekko-http-core 1.1.0).
   - Revised D3 and the spec take source headers out of the rule. The rule is now: `bodyContentType`, then the
     connector default `Content-Type` (only for a request with a body), then `application/json`. A legacy connector
     default that does not parse is ignored and is never a `Left`. Only the connector default is removed from the
     raw-header list.
   - Effect on a connector with no `defaultHeaders`: `authShape.defaultHeaders` is empty, so the D2a merge equals
     `resolvedHeaders`. The connector-default step never fires, and the `parsedCt` and `Left` paths are unchanged.
     The composed request is identical, so AC2 and the spec's "Existing connectors behave the same" scenario now hold
     as written.
   - A GET source with an unparseable `Content-Type` header is pinned by a new 4.4 case.
   - Proposal "What Changes" (body-carrying requests whose source sets no `bodyContentType`) matches D3 and the spec.
2. **Round 2 non-blocking notes were taken up:**
   - Blank rows are ignored, and "changed" is compared on the normalised map (D6).
   - The form reads only string-valued stored entries (D6, test 4.8).
   - The `[redacted]` behaviour is listed as a risk for the PR.
   - Value trimming is tested (4.1).
3. **Premises re-checked against the code:**
   - `ConnectorAuthShape.read` calls `convertTo[Map[String,String]]`, and `parse` collapses any RuntimeException to
     `authType: "none"` (ConnectorAuthShape.scala:60,70-75). D4 fixes a real defect.
   - `ConnectorEntityService.create` and `update` store `config` without validation. PATCH replaces the config
     except `implicit` (ConnectorEntityService.scala:47-128). D1/D2 have a single place to sit, before any write.
   - The pending create path takes no `defaultHeaders`: `create-pending-connector-request.schema.json` has
     `additionalProperties: false`, and ConnectorCompletionService.scala:64-66 encodes the shape from typed fields.
     The only stored-config writers are therefore the two routes D1 covers, plus `ImplicitConnectorConfig`, which
     writes `Map.empty`.
   - `composeRequest` is the single composition seam for the persisted path, the dry run and the connection test
     (RestApiConnectorDriver.scala:122,225,313). D2a and D3 in one place cover all three.
   - `ConnectionTestFailure.secretsOf` redacts every request header value of 4 or more characters
     (ConnectionTestFailure.scala:121-140). D5 needs no code change, and the 4.5 GUARD framing is right.
   - `KeyValueListField` has the case-sensitive "only the last value is used" alert (KeyValueListField.tsx:32-37,79-83).
     D6's optional `rowError` prop is needed and is scoped correctly.
   - `EditConnectorModal` sends only `{name, baseUrl}` today (EditConnectorModal.tsx:42-46). The frontend
     `UpdateConnectorRequest` already has `config?` (types/connector.ts:59-63). The `disclosure-summary tap-expand-44`
     recipe exists and has four users (git grep).
   - No `schemas/` file covers the connector create/update body, so no schema delta is missing. Docs 5.1 and 5.2 are
     planned. helio-mcp stays as it is (connectorSchema.ts:39).
4. **Coverage and consistency:**
   - AC1 is covered by D8 and 4.6. AC2 is covered by D2a, D3 and 4.4.
   - Each driver-brief addition maps to a decision and a task: validation (D1, D2, 4.1, 4.2), never replacing the
     credential (D2, plus the existing filter), logging (D5, 4.5), UI (D6, 4.7, 4.8, 4.10), docs (5.1, 5.2) and no
     migration.
   - No TODO/TBD or deferred decisions. Tasks match the design.

### Verdict: CONFIRM

### Non-blocking notes

- **D3 vs. the spec's "source header wins" sentence, edge case.** Take a source with a `Content-Type` *header*, a
  connector default `Content-Type`, a body and no `bodyContentType`. D3 can be read two ways:
  - (a) The connector default is read from `authShape.defaultHeaders` before the merge. The connector value then
    becomes the entity type, and the source header is still dropped by Pekko. The connector wins, which contradicts
    the spec's "a source header of the same name SHALL win".
  - (b) The connector default is read after the D2a merge. The source header has removed it, so the request falls
    through to `application/json`. That is today's behaviour, and the source wins.

  Neither reading affects AC2, because both need a connector default. Implement (b): it agrees with the spec text
  and keeps pre-change behaviour. Pin it with one 4.4 case.
- **The Risks bullet on `[redacted]` is partly stale after D3.** The connector `Content-Type` becomes the entity
  content type, not a request header, so `secretsOf` no longer sees it and `application/json` will not be redacted.
  `apollo-require-preflight: true` ("true" is 4 characters) will still be redacted. Correct the line in the PR text.
- **Disclose a legacy-row change in the PR.** A connector already stored with a parseable `Content-Type` default
  (only possible through the raw API) changes its body content type from `application/json` to that value. This is
  the intended behaviour.
- tasks.md still has a template `## Standing Constraints` heading. This is cosmetic.
