## Context

`RefinementPatchSetGate.check` (HEL-2007) returns `Future[Option[String]]`. `RefinementService.parseAndValidate` turns
a refusal into `Left(String)`, which `runAttempt` feeds to `RefinementPrompt.repairMessage` and `runRepair` returns as
`ServiceError.UnprocessableEntity(errText2)` (kind `InvalidProposal`). The drawer (`RefinementDialog.errorCopyFor`)
shows an InvalidProposal message verbatim, then its own "Try refining your message with more specific detail."
So one string serves two readers: the model and the user. Owner ruling 2026-12-12 (ticket-drift escalation,
`proceed-as-written`): split it, keep `host:port` for the model, drop it for the user.

Goals: second-person user text on all three branches (REST host, SQL host, SQL TLS), value-free (no host, port, JSON
path, URL path, query, credential, database). Non-goals: see proposal.

## Decisions

### D1. A two-text refusal type
New `final case class GateRefusal(modelText: String, userText: String)` in `com.helio.services.patchsets`
(`private[patchsets]`). `RefinementPatchSetGate.check` returns `Future[Option[GateRefusal]]`. Model texts are today's
three strings, byte-for-byte (so HEL-2007's unit assertions on the model text, e.g. `startWith("edits[0].roots[0]:
api.example.com:443 is not a host")`, keep passing unchanged). User texts are constants, not formatted from the root.

### D2. Threading through RefinementService
`parseAndValidate` returns `Future[Either[GateRefusal, PatchSet]]`; a parse failure or a preview failure becomes
`GateRefusal(err, err)` (one text for both, today's behavior). `runAttempt` passes `.modelText` to `runRepair` (the
repair prompt is unchanged), and `runRepair`'s second-failure branch answers `UnprocessableEntity(refusal2.userText)`.
Only the second attempt's refusal reaches the user; the first attempt's refusal is never shown. Rejected: rewording
the shared text into second person for both readers. "You" in the repair prompt addresses the model, and the model
needs `host:port` and the JSON path to know what to fix.

### D3. The exact user texts (second person, plain, imperative, no product name)
These match the app's existing message voice ("Start a new conversation to continue.", "Try refining your message with
more specific detail."):
- REST host: `This change adds a source at a web address that isn't one of your saved sources or connectors, and you
  haven't typed it in this conversation, so it wasn't contacted. To use it, include its full URL in your message, or
  ask to use one of your saved sources instead.`
- SQL host: `This change adds a database source at an address that isn't one of your saved sources or connectors, and
  you haven't typed it in this conversation, so it wasn't contacted. To use it, include its connection URL in your
  message, or ask to use one of your saved sources instead.`
- SQL TLS: `This change adds a database source with TLS verification turned off, which you haven't asked for, so
  nothing was contacted. To turn verification off, say so in your message, for example with the word insecure.`

The REST host text is used for every REST refusal, including an unowned `connectorId` (target `None`) and a
`Host`-header override. Each text names none of the refused values and starts with no `edits[i].roots[j]` path.

### D4. One seam fixture for the texts
`shared-test-fixtures/refinement-refusal/user-texts.json`: `{"restHost": "...", "sqlHost": "...", "sqlTls": "..."}`.
The backend gate spec asserts each constant equals its fixture entry. The service and wired specs assert the `422`
message equals the fixture text. The drawer jest test renders a mocked InvalidProposal `422` carrying each fixture
text and asserts the drawer shows it verbatim, with the existing "Try refining" hint. This pins the client half of the
seam only (a client that rewrote or hid the server message fails it); the server half is pinned by the backend specs'
equality with the same fixture.

### D5. Test changes (red first)
- `RefinementHostGateSpec`: the refused-message assertions at :99 and :187 flip to `should not include host:port`,
  plus equality with the fixture text. :200 `include("tlsMode")` becomes equality with `sqlTls`. :165 stays, but it is
  NOT a model-text guard: it stringifies the whole second request, which also replays the model's first response
  (containing `refine-fixture.test:<port>`), so it passes whatever the repair message says (design-gate round 1, CR1).
  New repair-message assertions (REST host and SQL host cases): take ONLY the last message of `sendRequests(1)` (the
  repair user message). It must contain the refused `host:port` and `edits[0].roots[0]:`, must not contain the
  fixture's user text, and equals `RefinementPrompt.repairMessage(<expected model text>)` where practical. This is the
  model-text guarantee.
- `RefinementWiredHostGateSpec`: :138 flips to `should not include s"${fx.sqlHost}:${fx.sqlPort}"`, and :149 likewise
  for TLS. Each asserts equality with the fixture text on the PARSED `message` field of the JSON body (not `shouldBe` on
  the raw body). `assertNoSqlValues` stays everywhere.
- `RefinementPatchSetGateSpec`: existing model-text assertions move to `.modelText`, unchanged. Add assertions on
  `.userText` per branch: equality with the fixture (the real pin); excludes host, port, `edits[`, `the user`, the
  secret path/query, and the SQL database/user/password (`assertNoSqlValues`).
- Red order (CR2). Step 1: add the fixture and the Host and Wired spec assertions above. They compile on main, because
  the service API is unchanged. Run those two FULL spec files on main and commit the assertion-level red as `.txt`.
  Step 2: the gate-spec `.userText`/`.modelText` assertions cannot compile against main (`check` returns
  `Option[String]`), so they land together with implementation step 2.1. They are not claimed as a behavioural red. The
  red `.txt` says so explicitly.
- The drawer jest test (D4) is a GUARD, not a red (CR3). On main `errorCopyFor` already renders an InvalidProposal
  message verbatim, so it passes as soon as the fixture exists. It pins the client half of the seam only. It is
  labelled a guard in the red `.txt`.
- Mutations, each recorded red and then restored:
  - (a) answer the 422 with `modelText`: the Host and Wired user-message assertions fail on `host:port` and fixture
    equality.
  - (b) send `userText` in the repair prompt: the new repair-message assertions fail.
  - (c) swap the SQL host and REST host user texts: fixture equality fails.
  - (d) make `errorCopyFor`'s InvalidProposal branch return a fixed string, or drop the "Try refining" hint: the drawer
    guard fails.

## Risks / Trade-offs

- An external helio-mcp refinement caller now gets the user text without `host:port`. Accepted: the same reasoning
  applies, and the text still says what to do.
- The user can't see which address was refused. Accepted by the owner ruling: the user named the API themselves, and
  echoing a model-chosen host is the injection lure this removes.
- File sizes: the gate grows by about 15 lines (66 to about 85). The three specs grow modestly and none crosses ~400
  lines (164/210/155 today). If a split is needed, it goes in this PR.
