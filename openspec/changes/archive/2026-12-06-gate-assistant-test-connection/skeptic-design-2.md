## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD e9800e08149cd2ad6b04b932e7434b111749ba6e. The change dir is uncommitted, so I read the artifacts from
the worktree: ticket.md, proposal.md, design.md, tasks.md and specs/assistant-connection-egress/spec.md. I re-derived
every claim below from live code. I did not rely on skeptic-design-1.md's findings.

### What I verified (with evidence)

- **Owner ruling (c) is carried faithfully.** ticket.md records it. proposal "What Changes", design Context/D1-D5 and
  spec Requirement 1 state the same two sources of approved hosts: (1) the user's OWN saved connectors, `rest_api`
  sources and `sql` sources; (2) text the user typed in their OWN messages. A refusal tells the model to ask the user.
  The work is backend only, with no migration. The AC1 reading ("the user's typed message") is stated for the PR.
- **Every AC has a task.** AC1 (the gate): tasks 1.1-1.3, 2.1-2.4. AC2 (the prompt): tasks 1.6 and 2.6. AC3 (the
  deterministic injection test): tasks 1.4 and 3.1. That test uses a scripted transport only, per C9.
- **The gate placement is right and covers the only path.** `AssistantToolExecutor.execute` dispatches
  `test_connection` to `executeTestConnection` (l.177-207). That method decodes `RestApiConfigPayload`/
  `SqlSourceConfigPayload` and calls `testRest`/`testSql` directly. `verifiedConfigs` is updated only on `ok = true`,
  so a refused `Left` never verifies a config. `requireVerifiedInlineRoot` (l.226-243) keeps the HEL-756 rule.
  `SourceService.testRest` also serves the ungated user route, which is why D1 rejects gating there.
- **D3 REST url path: the gate key comes from the same value the request uses.** `RestEphemeral.build` copies
  `payload.url` verbatim and drops `endpoint`/`queryParams`. `RestRequestComposer.buildEphemeralRequest` (l.163-172)
  builds the request with `Uri(config.url)` and no templating. `testConnectionEphemeral` (RestApiConnectorDriver
  l.342-346) sends that request unchanged. Parsing the same string with the same `Uri(...)` constructor therefore gives
  the same authority.
- **D3 connectorId path.** `testRest` with a `connectorId` runs under `ConnectorResolveContext.Owned(user)`
  (SourceInferTestOps l.70-73), so it already requires ownership. `composeRequest` templates only the endpoint and
  then calls `Uri(joinUrl(connector.baseUrl, resolvedEndpoint))`. `joinUrl` (RestRequestComposer l.17-22) returns the
  base for an empty endpoint and otherwise always leaves exactly one `/` at the seam, so endpoint text can only land
  in the path. D3's wording ("leaves exactly one `/`") is accurate.
- **D3 SQL rule is justified.** `buildJdbcUrl` (SqlConnectorDriver) interpolates raw `config.host`/`port`.
  `validateConfigShape` checks only the dialect and the database name. `user`/`password` travel as Properties, not
  URL text. Admitting only LDH/IPv4/IPv6 raw hosts closes the multi-host, URL-reshaping and `address=(...)` forms.
  The red cases in task 1.2 name them.
- **D5 "user Text blocks only" holds in live code.** The only user-role turns the assistant path builds are:
  - `AssistantService.seedHistory` (l.114-120): synthetic `ToolResult`s plus `Text(message)`.
  - `ClaudeClient` l.163: `ToolResult` blocks only.

  Web search results are assistant-turn `ServerToolResult`s. The prompt rides `system`. `RefinementConversationTurns`
  and `AuthoringConversationTurns` write to `AuthoringConversationRepository`, a different table, not the assistant
  transcript. The client-writable user turns are `firstMessage` and `POST .../:id/messages`
  (AssistantConversationRoutes l.235, 247-249). Both are owner-scoped, and the design's Risks section names them.
  The frontend auto-send carries only typed palette text (`useAskAssistantAction.ts` l.28). The FirstRun draft is
  prefilled, and the user still sends it.
- **D4 enumeration choices are grounded.**
  - `ConnectorRepository.findAll(user)` (l.201-206) is unpaged with an explicit `ownerId` filter under the user
    context.
  - `findOwnedIds` (DataSourceReadOps l.40-43) is the stated pattern for the new projection.
  - `ApiRoutesServiceWiring.scala` (316 lines) has `connectorRepo`, `dataSourceRepo` and `dbContext` in scope at
    l.278, where `AssistantService` is constructed.
- **D9 is grounded.**
  - `AssistantStopMessages.classify` (l.26-29) counts every `isError` result.
  - `failureBudgetMessage` (l.40-52) quotes the last failure's first line.
  - `FailedToolCall` carries `name` and `message`, so a prefix-based refusal category is implementable.
- **Existing tests.** `test_connection` is scripted in exactly the specs the design lists, plus
  `ProposalRestPaginationCarryoverSpec`. `AssistantServiceSpec`, `AssistantConversationRoutesFixture` and
  `AssistantProposalToolSchemasSpec` only name the tool or decode its examples. The golden fixture is
  `backend/src/test/resources/assistant/proposal-tool-schemas-golden.json`.
- **File-size budget (C11).** Current sizes: `AssistantToolExecutor.scala` 350 lines, `AssistantService.scala` 269,
  `AssistantStopMessages.scala` 59, `ApiRoutesServiceWiring.scala` 316. The gate goes in its own file, so all of them
  stay within budget.
- **No internal contradictions, placeholders or hand-waving found.** These pairs agree with each other:
  - The refusal text in D1 and in spec Requirement 4.
  - The port rules in D5 and in the spec.
  - The IDN path in D5/D6 and in the spec's `Bücher.example` scenario. Raw-text extraction plus `IDN.toASCII` is
    used, so Pekko never sees the non-ASCII host.

### Verdict: CONFIRM

The design is sound enough to implement. Each of round 1's six concerns is now resolved in the artifacts, and I
checked each resolution against the code myself:

- SQL/REST host precision: D3 and D6.
- The IDN extraction path: D5.
- The existing-test plan: "Existing tests that change", task 2.7.
- Unpaged enumeration: D4.
- Refusal stop text: D9.
- The wiring file: the Wiring section.

### Non-blocking notes

1. **Constructor ripple is wider than the listed specs.** Adding collaborators to `AssistantService` or
   `AssistantToolExecutor` breaks compilation at about a dozen test construction sites the design does not list:
   - `AssistantModelSwitchSpec`
   - `AssistantThinkingSeamSpec`
   - `AssistantColumnLoopSpec`
   - `AssistantModelSelectionRoutesSpec`
   - `AssistantConversationRoutesFixture` (two sites)
   - `ClaudeRoutesChatGateSpec`
   - `WorkspaceSharedDashboardsSpec`
   - `AssistantStandingsFixture`

   A default (fail-closed, empty) `SavedHostLookup` parameter avoids that churn. The "list any other red spec" clause
   in task 2.7 already covers it.
2. **Stored `rest_api` sources carry a `connectorId`, never a bare `url`.** `DataSourceConfigCodec.decodeRest`
   returns `legacy-unmigrated` for a url-only row. `createRest` synthesizes an "Auto:" connector for a bare url. So a
   saved REST host comes from the owned-connector list in practice. Build the more-than-one-page test in task 1.3 on
   `sql` sources, or on connectors, so it proves something real. The spec scenario "owns a `rest_api` source whose url
   is ..." is realized through that source's Auto connector.
3. **SQL bare IPv6.** D3 admits a bare IPv6 literal, and `buildJdbcUrl` then emits `jdbc:mysql://2001:db8::1:3306/...`.
   Connector/J's parse of that is ambiguous. Because matching is exact equality on approved keys, this is not an
   exfiltration path. Still, either admit only bracketed literals for SQL or pin the driver's behavior in a test.
4. **IDNA2003 deviation characters.** `java.net.IDN` maps typed `faß.de` to `fass.de`, and does the same kind of
   mapping for `ς` and ZWJ/ZWNJ. Under IDNA2008/UTS46 the same text means `xn--fa-hia.de`. Add one `HostKeySpec` case
   that pins the chosen behavior, so the owner's "IDN" requirement covers deviation characters explicitly.
5. **A typed SQL host with its port in prose is not approved.** "db.example.com, port 5433" approves only
   80/443/5432/3306. That is safe, and the model will ask the user to paste `host:5433`. Consider saying so in the PR.
6. **Define how the `%` check finds the raw authority.** D3 says "a raw authority containing `%`" but not how that
   authority is isolated. Using Pekko's parsed `authority` is simplest. The decoded host is what Pekko connects to, so
   either reading is safe.
7. **Keep credentials out of logs.** The new projection returns the full `config` JSON, which includes SQL passwords.
   Keep the D2 "logged without user data" discipline, and never log a decoded row.
8. **D8 needs a mocked workspace search.** `AssistantServiceTestSupport.newService` builds `WorkspaceContextService`
   with a null fourth collaborator. The D8 spec will need a Mockito `WorkspaceSearchService.getResource` stub to
   return an Output detail with the injected `sampleRows`. Keep the D3/D8 mutation record (deleting the gate turns
   the test red) as the proof that the test is not tautological.
