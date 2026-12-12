## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD f1aed8d5552f6a1c1cedc73c625651f4fe2d7449 (the planning artifacts are untracked in the change dir).

### What I verified (with evidence)

- **Spawn guard.** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=bug/refinement-refusal-second-person/HEL-2089`.
- **Ticket and owner ruling.** `ticket.md` records the ruling: two texts, `host:port` kept for the model, a second-person user
  text with no host on all three branches, the wired `:138` assertion flipped, and a spec delta. proposal.md, design.md D1-D5,
  tasks.md and the spec delta all cover each point. I found no scope drift.
- **Live code matches the design's Context.** `RefinementPatchSetGate.check` returns `Future[Option[String]]` (gate :30), and
  `hostMessage`/`tlsMessage` (:57-65) are third person with `located.location` and `target.display`.
  `RefinementService.parseAndValidate` (:132) returns `Either[String, PatchSet]`. `runAttempt` (:168) passes the error to
  `runRepair`, which builds `priorMessages :+ Assistant(priorResponseText) :+ User(repairMessage(errorText))` (:180-182) and
  answers `UnprocessableEntity(errText2)` (:189). The D2 threading is sound. Only the second refusal reaches the user, and a
  parse or preview failure on either attempt keeps one text.
- **Drawer.** `RefinementDialog.errorCopyFor` (:31-40) returns `rawMessage` for InvalidProposal. :176-180 add "Try refining
  your message with more specific detail." D4's claim that the drawer shows the text verbatim with that hint holds.
- **Spec line references.** `RefinementHostGateSpec` :99, :165, :187 and :200 and `RefinementWiredHostGateSpec` :138 and :149
  are the lines the design names. File sizes are 164, 210 and 155 lines, as claimed.
- **No other consumer of the strings.** A grep for `is not a host|saved sources or connectors|tlsMode other than` finds only
  the gate, its spec, the main spec and unrelated assistant-gate files (the assistant keeps its own texts, a non-goal). A
  `*.ts` grep, which also covers helio-mcp, finds nothing.
- **Spec delta.** It MODIFIES the existing `Requirement: A refused refinement root SHALL use the existing repair and error
  path` with the exact name, keeps its three scenarios, and adds two scenarios: user text and model repair text.
- **D3 texts.** They are second person, contain no host, port or JSON path, and use the app's plain imperative voice. The
  guidance is accurate against `UserTypedHosts`: a full URL or connection URL is always extracted.
- **Mutation (b) analysis.** Detailed under Change Request 1.

### Verdict: REFUTE

### Change Requests

1. **D5 mutation (b) would not go red, so nothing guards the model-text half of the ruling.** D5 says that sending
   `userText` in the repair prompt fails the `RefinementHostGateSpec:165` assertion. It does not.
   `transport.sendRequests(1).toString should include(s"${fx.name}:${fx.httpPort}")` stringifies the whole second request.
   That request includes the model's own first response, replayed as the assistant turn (`RefinementService.scala:181`). The
   first response is the canned `pipelineCreate(restRoot(fx.restUrl()))`, and `restUrl` is `s"http://$name:$httpPort$path"`
   (`RefinementEgressFixture.scala:59`). So the request always contains `refine-fixture.test:<port>`, whichever text the
   repair message carries.
   - **Required fix:** add an assertion scoped to the repair user message alone, the last message of `sendRequests(1)`. That
     message must contain `s"${fx.name}:${fx.httpPort}"` and `edits[0].roots[0]:`, and must not contain the fixture
     `restHost` text. It could also equal `RefinementPrompt.repairMessage(<model text>)`.
   - Do the same for a SQL host case if the executor wants model-text coverage there.
   - Update D5 and task 3.2 so that mutation (b) names this new assertion, not :165.
2. **The red plan in D5 and tasks 1.2/1.6 does not work as sequenced.** Task 1.2 adds `.userText`/`.modelText` assertions to
   `RefinementPatchSetGateSpec`. On main, `check` returns `Option[String]`, so those lines do not compile. A test-source
   compile error fails the whole backend test compilation. The 1.6 run would then show no assertion red at all, including
   from the Host and Wired specs, whose flipped assertions are the real behavioural red on main. D5 also says the gate spec's
   new assertions "run against main", which is wrong.
   - **Required fix:** state the order. First add the fixture and the Host and Wired spec assertions (1.1, 1.3, 1.4), which
     compile on main. Run those spec files and commit that assertion-level red.
   - Then add the gate-spec `.userText` assertions. Record their red honestly as a compile failure, which proves nothing
     about behaviour, or add them together with 2.1.
3. **The drawer jest test (D4/1.5) is a guard, not a red. Label it and give it a mutation.** On main, `errorCopyFor` already
   renders an InvalidProposal message verbatim, so a mocked `422` carrying the fixture text passes as soon as the fixture
   exists. D4 also overstates it: with a mocked 422 it pins the client half of the seam, not "the wire-to-drawer path".
   - **Required fix:** call it a guard in the design and in the red `.txt`.
   - Add a mutation to task 3.2 that turns it red. For example, have `errorCopyFor`'s default branch return a fixed string,
     or drop the hint.

### Non-blocking notes

- **Fixture equality in the Wired spec.** `refine()` returns the raw JSON body. Assert equality on the parsed `message` field.
  `include(fixtureText)` on the raw body also works, because apostrophes are not JSON-escaped. Do not use `shouldBe` on the
  body.
- **REST text in the Host-header and unowned-connector cases.** The REST text is reused for a `Host`-header override, where
  the user did type the URL host, and for an unowned `connectorId`. "You haven't typed it in this conversation" is slightly
  inaccurate there. The owner ruling and the ticket accept a single constant, so I am not blocking on it.
- **Wording of the REST text.** "This change adds…" refers to a change the user never sees, because it was refused.
  "The suggested change adds…" would read more clearly. This is optional.
- **"includes you/your".** The gate-spec check is trivially satisfied by "your". Fixture equality is the real pin, which is
  fine.
