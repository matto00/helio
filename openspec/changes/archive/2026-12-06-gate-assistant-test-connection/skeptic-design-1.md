## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD e9800e08149cd2ad6b04b932e7434b111749ba6e (the change dir is uncommitted; artifacts read from the worktree).

### What I verified (with evidence)

- **test_connection is the only assistant tool that reaches a model-chosen host: CONFIRMED.**
  `AssistantToolExecutor.execute` (l.102-111) dispatches 7 tools. `find`/`get_resource` are DB reads. The
  `propose_pipeline`/`propose_combined` dry run does fetch inline rest/sql roots (`PipelineProposalService.validate`
  l.90-98 -> `dryRun`), but `requireVerifiedInlineSource` runs first and needs the exact config to be in
  `verifiedConfigs`. A `newConnector` draft can never verify: `ProposalRestApiConfig.toRestApiConfigPayload` drops
  `newConnector`, and `ProposalStructureOps` l.94 requires exactly one of connectorId/url/newConnector, so the converted
  payload has neither id nor url and `testRest` returns `Left`. Inline csv roots are rejected by `ProposalDryRunOps` l.71.
  The only outbound HTTP call sites are `RestRequestIssuer`, `ContentSourceSupport.fetchUrl` (source create only, not
  reachable from the proposal or patch-set paths), the Claude transport, Resend and OAuth.
- **joinUrl cannot move a connector's authority: CONFIRMED, with a wording fix.** `RestRequestComposer.joinUrl` l.17-22
  always leaves a `/` at the seam when the endpoint is non-empty (it collapses or inserts one), and an empty endpoint
  returns the base URL. So the endpoint always lands in the path. The design's wording "always inserts `/`" is slightly
  wrong, but its conclusion holds. Task 1.2's endpoint-form test is still worth keeping.
- **The ephemeral url path is untemplated: CONFIRMED.** `RestEphemeral.build` copies `payload.url` verbatim, and
  `buildEphemeralRequest` (l.163-172) builds the request with `Uri(config.url)` and no `TemplateInterpolator` call.
  Pekko `singleRequest` does not follow redirects (`ContentSourceSupport` l.180 comment).
- **No server-authored Text block goes into a user turn: CONFIRMED for the server.** Only
  `AssistantService.seedHistory` (l.114-120) puts a `Text` into a User turn, and it puts the raw `message` there. Its
  synthetic blocks are `ToolResult`. `ClaudeClient` l.163 builds tool-result user turns from `ToolResult` blocks only.
  Web search results are `ServerToolResult` blocks in assistant turns. The prompt rides `system`. Client-supplied text
  can still reach user turns through `POST .../assistant-conversations` (`firstMessage`) and
  `POST .../:id/messages` (raw `turns`) (`AssistantConversationRoutes` l.235, l.247-248). Both are owner-scoped and
  authored by the principal. Frontend prefill: the palette `autoSend` sends only the typed query
  (`useAskAssistantAction.ts` l.28). `FirstRunRefineBar` prefills a draft built from the user's own CSV, dashboard and
  pipeline names (`firstRunDraft.ts`), and the user still sends it.
- **A fresh executor per turn: CONFIRMED** (`AssistantService.converse` l.66). The history comes from the
  owner-scoped transcript blob (`AssistantConversationRoutes` l.165, `AssistantConversationRepository.findById(id, ownerId)`).
- **Owner-scoped lists exist, but one is paginated.** `ConnectorRepository.findAll(user)` (l.201-206) filters on
  `ownerId`. `DataSourceReadOps.findAll(ownerId, page, tag)` (l.19-35) filters on `owner_id` but is **paginated**
  (`Page`, capped by `Page.MaxLimit`). See CR4.
- **SQL host handling: a parser differential is possible.** `SqlConnectorDriver.validateConfigShape` (l.70-74)
  validates only the dialect and the database name. `buildJdbcUrl` (l.77-83) interpolates the **raw**
  `config.host` into `jdbc:postgresql://${host}:${port}/...` and the MySQL equivalent. Nothing validates the shape of
  `host`. See CR1.
- **Existing tests drive test_connection without an approved host.** `AssistantToolExecutorGateSpec`,
  `AssistantToolExecutorSpec`, `AssistantToolExecutorRemoteErrorCapSpec`, `AssistantServiceFailureBudgetSpec`
  (l.76-83), `AssistantServicePromptHistorySpec`, `AssistantTelemetrySpec`,
  `ProposalRestPaginationCarryoverSpec` (l.217, l.247) and the golden fixture
  `src/test/resources/assistant/proposal-tool-schemas-golden.json` (pinned by `AssistantProposalToolSchemasGoldenSpec`,
  which requires every description to stay unchanged). See CR3.
- **Failure-budget stop text.** `AssistantStopMessages.classify` (l.26-29) counts every `isError` result, and
  `failureBudgetMessage` (l.42-51) tells the user "I couldn't connect to the source after N tries. The last error was:
  <first line of the error>". See CR5.
- **Wiring site.** `AssistantService` is constructed in `api/ApiRoutesServiceWiring.scala` l.278 (316 lines), not in
  `ApiRoutes.scala`.
- **Test support exists** for a deterministic D8: `AssistantServiceTestSupport.FakeToolTransport`/`newService`, and
  `SourceService` is Mockito-mockable (used in `AssistantToolExecutorGateSpec` l.77).

### Verdict: REFUTE

The approach (the gate in the executor, typed hosts from user Text blocks only, saved hosts owner-filtered, exact
`HostKey` equality, deterministic injection test) is sound and matches the owner's option (c). But the owner
explicitly required that "host" be defined precisely, including "SQL host:port", with the tricky forms tested red
first. The SQL half of that definition has a real hole, and a few planning gaps would derail or silently weaken
execution.

### Change Requests

1. **Define the SQL host precisely and close the JDBC parser differential (design D3/D6, spec "Host keys are
   canonical", tasks 1.1/1.2).** `buildJdbcUrl` interpolates the raw `config.host`. pgjdbc reads a comma in the host as
   a multi-host list (`a.com:5432,attacker.net`). A `/`, `?`, `#` or `&` in the host reshapes the URL: the path,
   or query parameters that outrank driver Properties, which is the same reason HEL-998 validates `database`. MySQL
   Connector/J accepts `address=(host=...)(port=...)` and `(host=...,port=...)` host forms. A bare IPv6 literal is
   ambiguous unless bracketed.

   D6 only lower-cases, strips one trailing dot and runs `IDN.toASCII`. It never says that a host containing these
   characters is refused, and it never says the key is computed from the exact string that reaches `buildJdbcUrl`.
   Exact-match makes most forms hard to exploit, but the definition must be explicit. Specify:
   - (a) the SQL `host` must be a single DNS name (LDH labels) or an IPv4 literal, or a bracketed (or explicitly
     specified) IPv6 literal. Anything else is refused: `:`, `,`, `/`, `?`, `#`, `@`, `&`, `=`, `(`, `)`, `%`,
     whitespace, control characters.
   - (b) a raw host that matches a key only *through* IDN mapping, such as full-width letters or dots, or the
     map-to-nothing characters (soft hyphen, ZWSP), must not be sent to the driver raw. Either refuse any host whose
     raw form differs from its canonical form other than by case and one trailing dot, or define the rewrite and show
     that the driver receives the canonical form.
   - (c) red tests for `db.example.com:5432,attacker.net`, `attacker.net/db?socketFactory=x&`,
     `address=(host=attacker.net)(port=3306)`, a full-width-dot host, and an IPv6 literal in both forms.

   Apply the same "the gate's raw input equals what the request uses" rule to REST. Say explicitly that the REST key is
   taken from the parsed `Uri.authority.host.address` and `effectivePort` (the values Pekko connects to, after
   percent-decoding), and add a red test for a percent-encoded host (`https://attacker%2Eexample.net/`) and for a
   relative url with a `Host` header.

2. **Resolve the IDN contradiction between D5 and the spec scenario.** D5 says user-typed URLs are "parsed with the
   same Pekko `Uri`". The spec scenario "Case, trailing dot and IDN forms match" needs `https://Bücher.example/`, typed
   by the user, to approve `xn--bcher-kva.example`. Pekko's URI parser is not shown to accept non-ASCII reg-names; I
   did not run it, but if it rejects them, the extractor as specified drops the typed host and the scenario cannot pass.
   State how a Unicode host in typed text is extracted (for example, isolate the authority, IDN-map the host, then parse
   it), and add a test of what the REST target path does with a non-ASCII host, refused or mapped, so the behaviour is
   pinned rather than assumed.

3. **Plan the update of existing tests and the golden fixture (tasks section 2/3).** After the gate, every existing
   spec that runs `test_connection` against an unsaved and untyped host will be refused. The specs are listed above:
   `AssistantToolExecutorGateSpec`, `AssistantToolExecutorSpec`, `...RemoteErrorCapSpec`,
   `AssistantServiceFailureBudgetSpec`, `AssistantServicePromptHistorySpec`, `AssistantTelemetrySpec` and
   `ProposalRestPaginationCarryoverSpec`, plus the `AssistantToolExecutorSupport`/`AssistantServiceTestSupport`
   constructors. D7's tool-description sentence also changes `proposal-tool-schemas-golden.json`, which
   `AssistantProposalToolSchemasGoldenSpec` pins.

   Add a task that lists them and says how each gets an approved host (a typed host in the scripted user message, or a
   stubbed `SavedHostLookup`) **without weakening any assertion**, and that regenerates the golden fixture as a
   deliberate, reviewed change. Otherwise the executor discovers a red suite mid-cycle and edits fixtures ad hoc, which
   is exactly the "fixture change is a symptom" trap.

4. **Specify full enumeration of the owner's sources (design D4, task 2.3).** `DataSourceReadOps.findAll(ownerId,
   page, tag)` is the only owner-scoped list and it is paginated (`Page.MaxLimit`). D4's "existing repository files are
   read, not edited, unless a narrow owner-scoped list query is genuinely missing" leaves the implementer to call it
   with one page, which silently drops saved hosts for users with many sources. State the choice: a new unpaged
   owner-scoped projection (owner_id + user context, like `findOwnedIds`, returning only kind and config), or an
   explicit page loop. Add a test with more sources than one page.

5. **Define what the user sees when refusals exhaust the failure budget (D1, AssistantStopMessages).** Three refused
   calls end the turn through `failureBudgetMessage`. With `names == Set("test_connection")` the user reads "I couldn't
   connect to the source after 3 tries. The last error was: test_connection: attacker.example.net is not one of your
   saved sources ... Ask the user to paste or confirm this URL ...". That message is wrong, it shows an instruction
   meant for the model, and it puts the injected host in front of the user with a prompt to paste it, which is the
   very act that approves it. Specify the classification (for example a distinct refusal category with its own
   user-facing sentence that does not invite pasting an unnamed host) and test it. Also specify what the refusal echoes
   when the target does not parse into a host key (no raw echo, or a length-capped canonical form).

6. **Fix the stated wiring file.** The proposal and design say "`ApiRoutes` wiring". The construction site is
   `api/ApiRoutesServiceWiring.scala` l.278. Name it so the C11 size check and the reviewer look at the right file.

### Non-blocking notes

- D5 typed-host extraction runs once, before the loop, so same-turn tool results can never contribute. The cross-turn
  case (an injected row in a *prior* turn's tool_result, then "go ahead" in this turn) is the realistic attack. Consider
  adding it to the D8 end-to-end spec as well as `UserTypedHostsSpec`.
- Risks section: a human-applied proposal with a `newConnector` draft whose `baseUrl` came from injected content makes
  that host "saved" for later turns. This is accepted because a human applied it, but say so. Also note that
  `POST .../:id/messages` and `firstMessage` let any client of the principal (including a PAT/MCP agent) write
  user-role text, which counts as "typed".
- The connectorId membership check should compare parsed UUIDs, not raw strings: `findByIdOwned` uses
  `UUID.fromString`, so an upper-case id would otherwise be refused spuriously.
- Typed `http://host` approves only port 80, so a later `https://host` call is refused. That is correct under the
  ruling, but worth a sentence so the behaviour is intentional.
- Consider `IDN.USE_STD3_ASCII_RULES` (or an explicit LDH check) in D6, so non-hostname ASCII is refused rather than
  passed through.
