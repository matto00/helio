## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed tree: HEAD b4a3078c8666154c50134919db716203d273638a (change dir untracked), artifacts ticket.md, proposal.md,
design.md, tasks.md, specs/assistant-sql-tls-consent/spec.md.

### What I verified (with evidence)

- **Executor dispatch and gates (D4.1, D4.2).** `AssistantToolExecutor.scala` (376 lines) dispatches 7 tools (l.108-118).
  `executeTestConnection` decodes `sql` into `SqlSourceConfigPayload` (l.210), runs `admitted(checkSql)` (l.214) and
  records `VerifiedConfig.Sql` only on `ok` (l.218). `requireVerifiedInlineRoot` gates `propose_pipeline` and
  `propose_combined` by whole-config equality (l.246-265). `CombinedProposal` is `(pipeline, dashboard)` only
  (`CombinedProposalProtocol.scala:20`), so `pipeline.roots` is its only SQL carrier. The D4.1 and D4.2 call sites are
  correct and sufficient for those tools.
- **Patch-set coverage (D4.3, D4.4).** `AssistantPatchSetGate.scala` checks `pipeline`/`create` inline roots before
  `preview` (l.17-35). I checked the other patch-set paths that could carry a SQL config:
  - `dataSource` create accepts only `dataset` (`PatchSetDataSourceResolvers.scala:77-80`).
  - `dataSource` update is name-only (`PatchSetProtocol.scala:141-143`).
  - `pipeline` update is `UpdatePipelineRequest(name)` (`PipelineProtocol.scala:86`).
  - Step create and update carry a step `config` with no inline source payload. `sqlConfig` appears only in
    `PipelineProposalProtocol` and `PipelineProtocol` roots.
  - Target kinds are `PatchSetTargetKinds.All` (6 kinds, no root kind).

  D4's claim that this covers every assistant tool path holds.
- **Payload keeps the raw value (D3).** `SqlSourceConfigPayload.tlsMode: Option[JsValue]` (`SourceConfigPayloads.scala:22`)
  keeps `"INSECURE"` and `false` raw. `SqlTlsMode.parse` matches exactly (`SourceConfigs.scala:17-21`). Refusing
  anything other than absent, `null` or `"verify"` fails closed, as D3 says. Note that the non-write `toDomain`
  (`SourceConfigPayloads.scala:79`) silently coerces an unknown value to Verify, so D3 must not lean on it.
- **The user's own text (D1).** `UserTypedHosts.from` takes `Text` blocks of user-role turns plus `message`
  (`UserTypedHosts.scala:22`). `ClaudeClient` builds loop user turns from `ToolResult` blocks only
  (`ClaudeClient.scala:162-163`). `seedHistory` adds only synthetic `ToolResult`s plus the user's `Text`
  (`AssistantService.scala:118-124`). So the selection is injection-safe with respect to tool results, sample rows and
  web search, and reusing it is sound.
- **TLS refusal shape on the assistant path (D5).** `testSql` goes through `ConnectionTest.run`
  (`SourceInferTestOps.scala:57-61`), which maps `Left(err)` to `Right(TestConnectionResponse(ok = false, error =
  Some(err)))` (`ConnectionTest.scala:33-36`). `SqlConnectionProbe.test` maps `SqlTlsRefusedException` to
  `SqlTls.RefusedMessage` (`SqlConnectionProbe.scala:33-35`), and `SqlConnectorDriver.testConnection` calls that probe
  (l.349-358). So on the executor path a TLS refusal is always `Right(ok = false, error = Some(RefusedMessage))`, never
  a `Left`. The design's "HEL-1964 makes the connection test answer it as a 422-class refusal" describes the HTTP route,
  not this path.
- **Test feasibility (D7).** `AssistantTestConnectionInjectionSpec.scala` already drives `converse` end to end with
  `FakeToolTransport` and a mocked `SourceService.testSql`, with `verify(..., never())` available. The D7 converse spec
  is feasible and deterministic. The golden spec is `AssistantProposalToolSchemasGoldenSpec.scala`; D7 calls it
  `AssistantProposalToolSchemasSpec`.
- **Refinement surface.** HEL-2007 (Linear, Backlog) confirms that the refinement prompt offers a `pipeline` create
  with an inline `sqlConfig` root, and that `RefinementService` previews (dry-runs) it. HEL-2007's acceptance criteria
  are a host rule only and say nothing on `tlsMode`.

### Verdict: REFUTE

Each defect below is narrow, but CR1 is a fail-open in the core consent rule, which is the security property this
ticket exists to enforce.

### Change Requests

1. **D2 fails open on ordinary sentences, and it contradicts the spec.**
   - The spec says "the word `insecure` used as an instruction". D2 instead makes the bare word `insecure` anywhere a
     positive match.
   - D2 also checks only negations *before* the match, from a short list.

   Under D2 as written, each of these grants consent:
   - "Insecure connections are not allowed here." (negation after the match)
   - "That sounds insecure." (descriptive use)
   - "We can't skip certificate verification." (`can't` and `cannot` are not in the list)
   - "I'm worried the old setup was insecure."

   These turn the consent gate open on text that refuses the downgrade. Revise D2 as follows:
   - (a) `insecure` counts only in an instruction form: for example "use insecure", "set (it | tlsMode | the source) to
     insecure", "insecure is fine/ok", or a message whose whole trimmed text is `insecure`, which is the reply the ask
     instruction requests.
   - (b) A negation anywhere in the sentence skips it. The list must include at least can't, cannot, mustn't,
     shouldn't, won't, wouldn't, not, never, no, don't/dont, avoid. Fail-closed false negatives are acceptable here.
   - (c) Add the four sentences above as negative rows to the D7 `AssistantTlsConsentSpec` table and to the spec's
     "A question or a negation does not count" scenario (or a new descriptive-use scenario).
   - (d) Make the spec and D2 agree on what "the word insecure" means.

   This is within the planner's authority and does not need an owner escalation (see notes).
2. **Pin D5 to the real result shape.** State in D5 that, on the executor path, a TLS refusal is
   `Right(TestConnectionResponse(ok = false, error = Some(SqlTls.RefusedMessage)))`, with the evidence cited above.
   - Detection is equality of `error` with `SqlTls.RefusedMessage`.
   - The D7 converse case must script `testSql` to return exactly that `Right(ok = false, ...)` shape. A `Left` mock
     would pass while exercising a branch production never takes.
   - Name the mutation that proves the augmentation: drop the append, and the named test goes red.
   - Say whether the augmented tool result stays a non-error `Right` (as today) or becomes `isError`. If it becomes an
     error, it now counts against the HEL-1637 failure budget (`AssistantStopMessages.failureBudget`). Decide this
     explicitly.
3. **Dispose of the refinement surface explicitly.** `RefinementService` is a second model-authored, conversational
   path. Its patch-set `pipeline` create can carry an inline `sqlConfig` with `tlsMode: "insecure"`, which preview
   dry-runs and a user can apply. Neither this design nor HEL-2007's acceptance criteria cover the `tlsMode` half.
   Add a Planner Note or Non-goal with one of these dispositions:
   - (a) It is in scope. Run `AssistantTlsConsent.check` on refinement pipeline-create inline sql roots before
     `preview`, with consent from the refinement conversation's user messages.
   - (b) It is out of scope, with the reason (for example, "the owner rule names the workspace assistant"), and the
     orchestrator is told to add the `tlsMode` rule to HEL-2007 or to file a follow-up.

   Silence here leaves the ticket's "never sends insecure" property true for one model surface only.
4. **The golden regeneration procedure is ambiguous for an intended change.** D6 says "regenerate the golden JSON
   through the existing golden spec's procedure". That procedure (`AssistantProposalToolSchemasGoldenSpec.scala`
   header) regenerates from the base tree, which would not contain `tlsMode`.
   - State that this change regenerates from the HEAD with `HELIO_GOLDEN_WRITE` on purpose, then runs `npx prettier
     --write`.
   - State that the reviewed fixture diff must contain only the `tlsMode` description text in `test_connection`,
     `propose_pipeline` and `propose_combined`.
   - Correct the spec name in D7 and tasks 2.7/3.2 (`AssistantProposalToolSchemasGoldenSpec`).

### Non-blocking notes

- **D2 product reading.** A phrase-based rule over the user's own typed text is a sound, code-enforced reading of
  "explicitly asked for it in this conversation". Reusing the HEL-1862 selection is injection-safe for tool results,
  sample rows and web search (verified above). One residual case is inherent: the user pastes third-party text that
  contains a downgrade instruction. That text is still the user's own message, so it counts as consent. Pasting
  `SqlTls.RefusedMessage` happens to be skipped by the "no" negation in its second sentence. After CR1(a) it is skipped
  structurally, but add it as a D7 negative row anyway. I do not recommend an escalation. Conversation-wide scope matches
  the ticket's wording.
- **D1 shared helper.** Factoring `UserOwnText` out of `UserTypedHosts` is good. `UserTypedHostsSpec` must stay green
  unchanged (task 2.1 says so).
- **D4.1 ordering.** Running the consent check before `admitted` is correct: no DNS lookup and no saved-host load on a
  refusal.
- **D4.2 defence in depth.** The equality check already blocks an untested insecure config. The extra pre-check at
  propose time is still worth having, because it returns the consent refusal rather than "call test_connection".
- **File length.** The executor is at 376 lines. The design's split contingency is appropriate. Keep the D5
  augmentation in `AssistantTlsConsent`, not inline.
- **AC3 timing.** "After a TLS refusal, the assistant asks the user" can only be proven at the tool-result and prompt
  level with a scripted transport. Say so in the D7 evidence, so the final gate does not expect a model-behaviour proof.
