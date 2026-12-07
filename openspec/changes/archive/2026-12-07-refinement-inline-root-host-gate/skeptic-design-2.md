## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed HEAD 7f47823ebce2cadee264fe2526677a61ae94bd47. The change dir is untracked and holds planning artifacts only. I judged the
current ticket.md, proposal.md, design.md, tasks.md and specs/conversational-refinement/spec.md against the live code. I did not
rely on round 1's narrative.

### What I verified (with evidence)

- **Exposure and gate placement (D1).** `RefinementService.parseAndValidate` (RefinementService.scala:121-134) sends the stripped
  patch set to `patchSetPreviewService.preview`. Both the first attempt (`runAttempt`, l.143-150) and the repair attempt
  (`runRepair`, l.152-177) go through it, and the second failure becomes `422 InvalidProposal` (l.174). In
  `PatchSetPipelineResolvers.scala:130-163`, `rootSpec` and `rootSchemas` dry-run every root through `ctx.rootDryRun.rootSchema`,
  and a preview runs this even for a roots-only create (l.159). A gate inside `parseAndValidate`, before `preview`, therefore
  covers every fetch path and the repair round, and needs no new error kind.
- **D3 host decision.** `AssistantConnectionGate.checkRest/checkSql` (AssistantConnectionGate.scala:40-60) hold the
  connectorId-ownership, Host-header, connectorId+url and port rules. Only `refuse` (l.62-67) carries the
  `test_connection`-specific text. Splitting the decision from the message is mechanical, and the assistant's messages can stay
  byte-for-byte. `ApprovedHosts` is public.
- **D3 root walk.** `AssistantPatchSetGate` (51 lines) matches `pipeline`/`create`, decodes with `createPipelineRequestFormat`, skips a
  non-blank `sourceId` and canonicalises the kind, the same way `rootSpec` does. Extracting this into one shared helper does not
  change behaviour. A blank `sourceId` is gated, but the resolver treats it as `Existing("")` and never fetches it, so the gate is
  stricter than the resolver there. That is harmless and fails closed.
- **D3 TLS and typed hosts.** `AssistantTlsConsent` and `UserOwnText` are `private[assistant]`. `check(Option[JsValue], Boolean)`
  admits None, JsNull and "verify". `askedForInsecure` and `UserTypedHosts.from` both read `UserOwnText.texts(history, message)`,
  so adding a `Seq[String]` entry point that the existing functions delegate to gives one extraction path. The spec now says
  "present, non-null and not verify", which matches `check`.
- **D3 wiring.** In ApiRoutesServiceWiring, `refinementServiceOpt` is at l.251 and `assistantSavedHostLookup` at l.271, so the
  round-1 null hazard is real. The lookup's inputs (`connectorRepo`, used at l.182, and the constructor param `dbContext`) exist
  before l.251, so moving the lookup up is feasible. The design moves it, shares it, requires a null lookup to fail loudly, and
  adds two mutations (wiring `Empty`, and the old order) behind a wired-service test.
- **Wired test is buildable.** `ApiRoutes` takes `dataSourceUrlResolveHost`/`dataSourceUrlIsBlocked` (ApiRoutes.scala:72-81,
  threaded to SQL paths), a positional `RestApiConnectorDriver`, `claudeConfigProvider` and `claudeTransportFactory`.
  `AskApiHarness.scala:161-168` already builds a full `ApiRoutes` with a scripted transport. A route-level test with a saved
  named-host source is therefore doable without an API key.
- **D4 user text.** `AuthoringDisplayTurn(role, text)` user entries are the raw `request.message`
  (RefinementConversationTurns.scala:56, 84). Turn 1's apiHistory user message is `RefinementPrompt.userMessage(ctx, msg)`, which
  carries grounding. Repair messages are server-written and never persisted (`apiHistory` stores only the user message and the
  final text, l.55, 83). Only successful turns persist. D4's choice, its stated consequence and the helio-mcp note are all accurate.
- **D5 messages.** `AssistantTlsConsent.RefusalMessage` ends "Do not retry: ask the user...". `RefinementPrompt.repairMessage`
  (l.150-153) demands ONLY a JSON object. D5 replaces the message with refinement wording, keeps the reused decision, leaves the
  consent Forms and negation list untouched, and requires both refusals to read correctly to the model and to the user in the
  drawer, with no path, query, header, body, credential or database. This resolves round-1 CR3. The spec's third requirement
  captures it testably.
- **D2 impact statement.** It now correctly says that a public API the user named but did not paste is refused. That follows from
  the AC "any other host is refused", so it is not a new product call.
- **D7 non-vacuity.** The egress seams exist and existing specs already map a `.test` name to loopback through them:
  `RestApiConnectorDriver(resolveHost=..., isBlocked=...)` in RestConnectorEgressGuardSpec.scala:196-261, and
  `SourceService.sqlResolveHost/sqlIsBlocked` (SourceService.scala:48-49), which `dryRunSqlSchema` passes to
  `SqlConnectorDriver.inferSchema` (l.253). REST create validation does no egress check of its own: the guard lives in the driver
  (SourceService.scala:133 comment). So a named-host fixture reached only through the seams gives a positive control that really
  connects. The design requires every zero-request case to have such a control, differing only in the admitting factor, plus the
  gate-removal mutation shown red on the injected REST, injected SQL and insecure-without-consent cases. That makes the ticket's
  third AC and the added-scope "fails first" AC provable, not vacuous. For SQL, a TCP accept happens before the TLS handshake under
  both `verify` and `insecure`, so the accept-count controls work for the consent and no-consent pair.
- **AC coverage.** AC1 (host rule): D1, D3, D4 and spec requirement 1. AC2 (reuse, no copy): D3 and C15. AC3 (deterministic,
  red on removal): D7 and tasks 1.1 and 4.1. Added AC1 (TLS consent with reused helper): D3 and D5. Added AC2 (red first, both
  cases): D7's insecure pair. The ticket's agent-note question (verify step or not) is decided in D2 with a reason. No scope
  drift, and no schema, route or contract change is needed (the 422 body shape is unchanged).
- **Spec delta.** The `conversational-refinement` capability exists (openspec/specs/conversational-refinement/spec.md). The delta
  uses ADDED requirements with scenarios.

### Verdict: CONFIRM

### Non-blocking notes

- Make the "host typed only in a server-written message" case the real repair path, not a synthetic message. The host refusal
  names `host:port`, so the repair prompt itself contains the refused host. A patch set that repeats the same injected host on the
  repair round must still be refused (end in 422 with 0 requests). This is the case that catches an implementation which builds
  user text from the live `repairMessages` vector.
- For the "apiHistory instead of display turns" mutation, name the case expected to go red. That is a grounding-only host, either
  on a continuation turn (the host is in persisted turn-1 apiHistory) or on turn 1 (the host is in the grounding-built user
  message). Pin which one, so the mutation record cannot be satisfied by an unrelated failure.
- The wired-service test needs the positional `RestApiConnectorDriver` (or the SQL path through
  `dataSourceUrlResolveHost/IsBlocked`) to admit the named host. Otherwise its positive control hits the production egress guard
  and shows 0 for the wrong reason. D7(b) already forbids that outcome, and this note is only where to look.
- The ports typed in user text must match the fixture's ephemeral port (`refine-fixture.test:<port>` or a URL with that port).
  Bare-host extraction only defaults to 80/443/5432/3306.
