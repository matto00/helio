## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD f1aed8d5552f6a1c1cedc73c625651f4fe2d7449. The planning artifacts are untracked in the change dir. I started no
servers and touched no database.

### What I verified (with evidence)

- **Spawn guard.** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=bug/refinement-refusal-second-person/HEL-2089`.
  I read the lane constraints first.
- **Owner ruling is covered.** The ruling in ticket.md has four parts: two texts, `host:port` kept in the model text, a
  second-person user text with no host on REST host, SQL host and SQL TLS, and Wired :138 flipped. Each part maps to
  design D1-D5 and to tasks 1.1-2.2. The spec delta MODIFIES `Requirement: A refused refinement root SHALL use the existing
  repair and error path`, and its header is byte-identical to `openspec/specs/conversational-refinement/spec.md:136`. It
  keeps the three existing scenarios and adds two: the user text and the model repair text. I found no scope drift.
- **Live code matches D1/D2.** `RefinementPatchSetGate.check` returns `Future[Option[String]]`. `refusal` has a separate REST
  branch and a separate SQL branch, so the gate can pick a separate SQL-host user text even though `hostMessage` is shared
  today. In `RefinementService`, `parseAndValidate` (:132) returns `Left(String)`. `runAttempt` (:168) calls `runRepair`.
  `runRepair` builds `User(repairMessage(errorText))` (:182) and answers `UnprocessableEntity(errText2)` (:189). These are
  the only call sites (grep). The split in D2 is sound: the first refusal reaches only the model, and only the second
  refusal reaches the user.
- **Round-1 CR1 (mutation b) is fixed.** `FakeClaudeTransport.sendRequests` is a `Vector[ClaudeApiRequest]`, and the request
  carries `messages` of `ClaudeApiMessage(role, content: String)` (`ClaudeWireModels.scala:21`). So the "last message of
  `sendRequests(1)`" is the repair user message alone, `RefinementPrompt.repairMessage(errorText)`, and nothing else. On
  main that message contains `refine-fixture.test:<port>` and `edits[0].roots[0]:`. With `userText` sent instead, neither is
  present, so mutation (b) goes red. D5 now also says that :165 is not a model-text guard.
- **Round-1 CR2 (red order) is fixed.** Steps 1.2 and 1.3 only touch the Host and Wired specs. Those call
  `service.refine` and the route and do not reference `check`, so they compile on main. Step 2.1 moves the gate-spec
  `.modelText`/`.userText` edits into implementation, and the plan says they are not a behavioural red.
- **The red would really go red on main.**
  - Host :99 and :187 flipped to `should not include host:port`: on main the message contains `host:port`, so these fail.
  - Host :200 and Wired :149 flipped to fixture equality: on main the message is the `tlsMode ...` model text, so these fail.
  - Wired :138 flipped: on main the body includes `fx.sqlHost:fx.sqlPort`, so this fails.
  - The new repair-message assertions pass on main by construction. They guard mutation (b) and are not a red. See note 1.
- **Mutations a-d.**
  - (a) Answering the 422 with `modelText`: the Host and Wired absence checks and the equality checks fail.
  - (c) Swapping the REST and SQL host user texts: the gate-spec fixture equality fails, and so does the Host SQL equality.
  - (d) Covered below.
- **Round-1 CR3 (drawer guard) is fixed.** `errorCopyFor` (`RefinementDialog.tsx:31-40`) returns `rawMessage` through
  `default`, and :176-180 render the "Try refining" hint for InvalidProposal. D4 and D5 now call the jest test a guard. They
  give it mutation (d) and say it pins only the client half of the seam.
- **The seam fixture follows the house convention.** The backend reads `../shared-test-fixtures/...` (e.g.
  `LayoutValidatorSpec.scala:16`). The frontend reads it by a relative path (e.g. `frontend/src/utils/aggregate.fixture.test.ts:12`).
- **The D3 texts are value-free and accurate against the live rules.**
  - None contains a host, port, `edits[` or "the user".
  - "you haven't typed it in this conversation" matches `continueBuffered`, where `userTexts` is the prior user display turns
    plus this message. It also matches `startBuffered`, where it is `Seq(request.message)`, and a failed first turn persists
    nothing.
  - A full URL or a `postgresql://` connection URL is extracted by `UserTypedHosts` (gate spec :112 and :141).
  - The word `insecure` is the consent form that `AssistantTlsConsent` documents as never depending on looser phrases
    (`AssistantTlsConsent.scala:15`).
- **No other consumer of the gate text.** A grep for `is not a host|saved sources or connectors|an unrecognised host` over
  backend tests, frontend and e2e finds only the refinement gate spec and the assistant's own gate suites. The assistant is
  a non-goal, and task 3.3 keeps it green.
- **File sizes.** The specs are 164, 210 and 155 lines, `RefinementDialog.test.tsx` is 209 lines and the gate is 66 lines.
  Nothing approaches ~400 lines.

### Verdict: CONFIRM

### Non-blocking notes

1. **Label the repair-message assertions in the red `.txt`.** They are a guard (green on main, red under mutation b), not
   part of the red. Write them so they cannot be skipped. In the same test, an earlier assertion failing on main
   short-circuits the later ones, which is fine for the red. Mutation (b) then has to be the run that shows them red.
2. **Wording in mutation (d).** `errorCopyFor` has no InvalidProposal branch. InvalidProposal falls through `default`.
   Either mutate `default`, or add an explicit case and mutate that. The existing test at `RefinementDialog.test.tsx:138`
   also asserts the raw message, so the guard is doubled, which is fine.
3. **"where practical" in D5.** The equality with `RefinementPrompt.repairMessage(<expected model text>)` is hedged with
   "where practical". The `contains host:port` / `contains edits[0].roots[0]:` / `excludes user text` assertions are the
   firm pin, and they are enough. The equality is a bonus.
4. **Naming in D2.** A parse failure or preview failure wrapped as `GateRefusal(err, err)` stretches the name. A neutral
   name such as `AttemptRejection` would read better. This is cosmetic.
5. **Leftover nits from round 1.** I am not blocking on either.
   - The REST text is reused for an unowned `connectorId` and for a `Host`-header override, where "include its full URL"
     does not help.
   - The SQL text says "saved sources or connectors", although connectors are REST-only.
