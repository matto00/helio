## Context

`RefinementService.parseAndValidate` (services/patchsets) sends every model patch set to
`PatchSetPreviewService.preview`, whose pipeline resolver dry-runs inline roots through
`PipelineRootDryRun.rootSchema` -> `SourceService.dryRunRestSchema` / `dryRunSqlSchema`: a live request to a
model-chosen URL/headers or SQL host, and for SQL a connection honouring the model's `tlsMode`.

HEL-1862 (9fa99c58f) built, in `services/assistant`: `HostKey` (canonical key, public), `UserTypedHosts` (public,
reads `UserOwnText`), `SavedHostLookup` / `RepositorySavedHostLookup` (public), `ApprovedHosts`,
`AssistantConnectionGate.checkRest/checkSql` (the host decision, but with a `test_connection refused:` message), and
`AssistantPatchSetGate` (`private[assistant]`, walks pipeline-create inline roots before preview and requires a prior
verified `test_connection`). HEL-2011 (7f47823eb) added `AssistantTlsConsent` (`private[assistant]`): `check(tlsMode,
consent)` and `askedForInsecure(history, message)`, both over `UserOwnText` (`private[assistant]`).

## Goals / Non-Goals

Goals: the ticket's five acceptance criteria. Non-goals: see proposal (no consent-wording change, no verify step, no
other entry points).

## Decisions

### D1. Gate before preview, in `parseAndValidate`
A new `RefinementPatchSetGate` runs on the stripped patch set before `patchSetPreviewService.preview`. A refusal returns
`Left(message)` from `parseAndValidate`, which the existing code already turns into the one repair round and then the
`422 InvalidProposal`. No new error kind, no route or frontend change.

### D2. Host rule alone; no verify step (the product question)
The assistant requires a prior `test_connection` because that tool is where its host rule lives and it lets the user
see the result before proposing. In refinement the preview's dry run is itself the first contact, and the gate puts the
same host rule (and the TLS rule) directly in front of it, so the outbound reach is identical: only saved or
user-typed hosts, under verified TLS unless the user asked. A verify step would add a second request to the same
admitted host and a new UI step in the refinement drawer for no extra protection.

What the user sees changes whenever an inline root's host is neither saved nor typed by the user. That is not only an
injected host: a public API the user NAMED but did not paste ("pull from the GitHub API") is refused too, because the
model supplied the URL from its own knowledge. The turn then ends in the model's repaired patch set (typically one with
no inline root) or the existing `422` invalid-proposal error, whose message the drawer shows verbatim (D5 makes that
message tell the user how to proceed). The ticket's AC mandates "any other host is refused", so this is the specified
behaviour, not a new product call; self-approved, not escalated (the design-gate skeptic concurred).

### D3. Reuse, not copy
- Host decision: reuse `AssistantConnectionGate`'s decision, not its message. Factor the decision out into a function
  that returns the refused key (or none) so both callers share one implementation, e.g.
  `AssistantConnectionGate.restDecision/sqlDecision: Either[Option[HostKey], Unit]` with `checkRest`/`checkSql` keeping
  their current messages byte-for-byte on top. This keeps HEL-1862's Host-header, connectorId-ownership,
  connectorId+url and port-range rules in one place. The assistant's tests must stay green unchanged.
- Root walk: factor the "pipeline create -> decode with `createPipelineRequestFormat` -> each root without a
  non-blank `sourceId`, canonical kind `rest_api`/`sql`" walk out of `AssistantPatchSetGate` into one shared helper both
  gates use, so the decode and the "which roots fetch" decision cannot drift. `AssistantPatchSetGate` behaviour and
  messages stay unchanged.
- TLS: call `AssistantTlsConsent.check` and its consent detection; do NOT copy or reword its phrases, Forms or
  negation list. Widen visibility minimally (e.g. `private[services]`) and add a text-sequence entry point
  (`askedForInsecureIn(texts: Seq[String])` or similar) that `askedForInsecure` itself delegates to.
- Typed hosts: add `UserTypedHosts.fromTexts(texts: Seq[String])` that `from` delegates to (through `UserOwnText`), so
  extraction is one code path.
- Saved hosts: `SavedHostLookup` injected into `RefinementService` (constructor param, default
  `SavedHostLookup.Empty`, fail-closed). Loaded lazily, only when a patch set has at least one inline rest/sql root; a
  lookup failure fails closed to typed hosts only, logging the exception class name only (as `TurnApprovedHosts` does).
- Wiring (ApiRoutesServiceWiring is a class with eager vals in declaration order): `refinementServiceOpt` (~l.251) is
  declared BEFORE `assistantSavedHostLookup` (~l.271), so referencing that val from the refinement arm would pass
  `null`, which a `Try`-wrapped load would silently "fail closed" on, admitting no saved host in production while
  service specs (which inject their own lookup) stay green. Move the lookup val above `refinementServiceOpt`, rename it
  to a shared name (e.g. `savedHostLookup`), and pass it to both services. A null lookup must not be silently tolerated:
  the gate's load must not wrap a null lookup into "empty" (fail loudly, or reject null at construction). Proven by a
  test that exercises the ACTUALLY WIRED `RefinementService` (route- or wiring-level) admitting a saved host, plus a
  mutation in D7 that wires `SavedHostLookup.Empty` (and one that reverts the declaration order) and turns it red.

### D4. "The user's own words" in refinement
User text = the `displayTurns` entries with role `user` of the loaded conversation (each is the raw `request.message`
as typed) plus the current `request.message`. Never `apiHistory`: its turn-1 user message is
`RefinementPrompt.userMessage(ctx, ...)` and embeds the grounding (source/dashboard/pipeline names and descriptions,
the injection vector), and repair turns are server-written user-role messages. On turn 1 the user text is just
`request.message`. The same text set feeds both typed hosts and TLS consent.

Only SUCCESSFUL turns are persisted (`startBuffered`/`continueBuffered` persist only on success), so a URL or an
`insecure` request typed in a turn that ended in `422` does not carry into the next message: the user must put the URL
(and any consent) in the message that asks for the pipeline, or in an earlier successful turn. Acceptable: it fails
closed, and D5's message tells the user exactly that. helio-mcp's refinement tool forwards an external agent's
`message` as the user's text; that is the caller's own request, the same trust level as the drawer.

### D5. Ordering and messages
Per root: TLS consent first (SQL), then host. First refused root wins (edit index, root index), message prefixed
`edits[i].roots[j]:`. Each refusal message goes to TWO audiences: the model (as the repair prompt, which demands
ONLY a corrected JSON object) and, on a second failure, the user verbatim in the drawer's `422` error. So each must read
correctly to both, and must not tell anyone to "ask the user" or "call test_connection":
- Host: name only the `host:port` display (or "an unrecognised host"); say it is not a host of the user's saved sources
  or connectors and the user has not typed it in this conversation; say the inline root must use a saved source by
  `sourceId` or be removed, and that to use this host the user should include its URL in their message.
- TLS: the DECISION is `AssistantTlsConsent.check` plus its consent detector (reused); the MESSAGE is a refinement line:
  `tlsMode` other than `"verify"` is refused because the user has not asked to turn off TLS verification; remove
  `tlsMode`, and a user who wants it should ask in their own message (for example with the word `insecure`).
  `AssistantTlsConsent.RefusalMessage` is NOT reused (its "Do not retry: ask the user ..." contradicts the repair prompt
  and misreads in the drawer). A new refusal sentence is not a consent phrase; the consent Forms/negation list are
  untouched (C15).
Never include path, query, headers, body, credentials or database name.

### D6. Prompt
Add one line to the refinement edit-shape prompt: an inline root may use only a host the user typed or a saved
source/connector (prefer `sourceId`), and must not set `tlsMode` unless the user asked. Keeps legitimate turns from
burning their repair round. Do not paste HEL-2011's consent phrases.

### D7. Tests (deterministic, red first)
New spec file(s) (RefinementServiceSpec is 261 lines; do not grow it past ~400), scripted `ClaudeTransport` returning
canned patch sets, no API key. Observe "no request" at the network level: a local fixture HTTP server that counts
requests for REST, a local `ServerSocket` that counts accepts for SQL.

The production egress guard (`ContentSourceSupport.isBlockedAddress`) already refuses loopback, so a fixture reached
as `127.0.0.1` would show 0 requests with or without the gate, making the proof vacuous. Therefore:
- (a) Use a NAMED test hostname (e.g. `refine-fixture.test`) mapped to the loopback fixture ONLY through the existing
  injectable seams: the REST connector driver's instance `resolveHost`/`isBlocked` and `SourceService.sqlResolveHost`
  (plus the SQL isBlocked seam it threads), as `AssistantPatchSetInjectionSpec` does. Only that hostname is admitted by
  the seam; the production defaults are not weakened.
- (b) Pair EVERY "0 requests / 0 accepts" case with a positive control using the same fixture, the same root config and
  the same seams, differing only in the admitting factor (the user typed the URL, the host is saved, or the user gave
  consent). The control must observe >= 1 request/accept, proving the 0 comes from the gate, not from the egress guard
  or an earlier preview validation failure.
- (c) Optionally also `verify(never)` on `dryRunRestSchema`/`dryRunSqlSchema` with a spied `SourceService`
  (supplements, does not replace, the network count).

Cases: injected REST host -> 0 requests (control: typed -> >= 1); injected SQL host -> 0 accepts (control: typed ->
>= 1); saved host admitted (control for an otherwise-refused host); grounding-only host (host appears in a source
name/description, so in the turn-1 `apiHistory`, but not typed) -> 0; host typed only in a repair-turn-like
server-written message -> 0; insecure without consent and an admitted host -> 0 accepts (control: same with consent ->
>= 1); repair path (first refused, repaired patch set valid); a wired-service test per D3. Plus unit tests for the
shared decision/walk refactor confirming the assistant gate messages are unchanged. Mutations, each recorded red:
remove the gate call (must be red on the injected REST, injected SQL and insecure-without-consent cases specifically);
skip the host check for SQL; skip the TLS check; feed `apiHistory` instead of display turns; wire
`SavedHostLookup.Empty` in `ApiRoutesServiceWiring`; restore the old declaration order (lookup after
`refinementServiceOpt`).

Design-gate round 2 notes (binding for the tests):
- The "server-written message" case is the REAL repair path: the host refusal names `host:port`, so the repair prompt
  contains the refused host; a repaired patch set that repeats the same injected host must still be refused (422, 0
  requests). This catches building user text from the live repair message vector.
- The "apiHistory instead of display turns" mutation must go red on a NAMED case: a grounding-only host on a
  continuation turn (host present in persisted turn-1 apiHistory). Pin it in the mutation record.
- The wired-service test must admit the named host through `ApiRoutes`' positional `RestApiConnectorDriver` (or
  `dataSourceUrlResolveHost`/`dataSourceUrlIsBlocked` for SQL), else its positive control hits the production egress
  guard and shows 0 for the wrong reason. `AskApiHarness` shows how to build `ApiRoutes` with a scripted transport.
- Typed URLs must carry the fixture's ephemeral port (`http://refine-fixture.test:<port>/...`); bare-host extraction
  defaults only to 80/443/5432/3306.

## Risks / Trade-offs

- Lowered usability for a user who names a host only via a saved source's description: they must type it or use
  `sourceId`. Accepted; same as the assistant.
- Refactoring shared gate code risks changing assistant messages: guarded by keeping the assistant suites green.
