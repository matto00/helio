## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed tree: HEAD b4a3078c8666154c50134919db716203d273638a (change dir untracked). Artifacts: ticket.md, proposal.md,
design.md, tasks.md, specs/assistant-sql-tls-consent/spec.md, and skeptic-design-1.md (the round-1 change requests).

### What I verified (with evidence)

- **CR1 (D2 fail-open) is resolved in substance.**
  - D2 now accepts only instruction forms: the whole message is `insecure`, `use insecure`, `set (it|tlsMode|...) to
    insecure`, `tlsMode: insecure`, `insecure is fine/ok`, or a turn-off/disable/skip verb plus tls/ssl/cert plus `verif*`.
  - A negation ANYWHERE in the sentence skips it. The list includes not, no, never, don't/dont, can't/cant, cannot,
    mustn't, shouldn't, won't, wouldn't and avoid, plus any `n't`. Questions are skipped too.
  - All four round-1 counterexamples are negative rows in the D7 table. They are also spec scenarios ("A question or a
    negation does not count", and the new "A descriptive use does not count").
  - The pasted `SqlTls.RefusedMessage` is a negative row. I checked the text (`SqlTls.scala:59-61`). Its sentence that
    contains "set the source's tlsMode to \"insecure\"" also contains "no" and "never", so both the negation rule and
    the row catch it.
  - The spec and D2 now say the same thing about descriptive use.
- **CR2 (D5 shape) is resolved.**
  - D5 pins the result to `Right(TestConnectionResponse(ok = false, error = Some(SqlTls.RefusedMessage)))` and cites
    the same evidence I re-read. `executeTestConnection`'s sql branch maps a service `Left` to a tool `Left`, and a
    `Right` to `response.toJson` (`AssistantToolExecutor.scala:209-222`).
  - Detection is by equality. The D7 mock is pinned to the `Right` shape.
  - The result stays a non-error, so the failure budget is decided explicitly.
  - The mutation that proves the augmentation is named: drop the `assistantInstruction` append.
- **CR3 (refinement surface) is resolved.** It is explicitly out of scope, with a reason: the owner rule names the
  workspace assistant, and the driver brief assigns the refinement gate to HEL-2007. A follow-up triage is assigned to
  the orchestrator at Delivery, and `check` is written so that surface can reuse it. The proposal's Non-goals agree.
- **CR4 (golden procedure) is resolved.**
  - D6 regenerates from this branch's HEAD with `HELIO_GOLDEN_WRITE`, then runs prettier. The spec writes the file
    before it compares (`AssistantProposalToolSchemasGoldenSpec.scala`, `sys.env.get("HELIO_GOLDEN_WRITE")` block), so
    that procedure works.
  - The expected diff is pinned to the `tlsMode` text in `test_connection`, `propose_pipeline` and `propose_combined`. I
    checked that claim against the fixture. The sql config text occurs exactly 3 times: inside test_connection,
    propose_pipeline and propose_combined, and not in propose_patch_set.
  - `AssistantProposalPatchSetSchemas.scala:3` imports `PipelineProposalSourceSchema` but does not embed it in the
    patch-set schema. The diff scope is therefore correct.
  - The spec names are corrected. `AssistantProposalToolSchemasGoldenSpec` and `AssistantProposalToolSchemasSpec` both
    exist under `backend/src/test/scala/com/helio/api/protocols/assistant/`.
- **The call sites are still correct against the code.**
  - `PipelineProposalProtocol.scala:29` and `PipelineProtocol.scala:68` (`CreatePipelineRootRequest`) both type
    `sqlConfig` as `SqlSourceConfigPayload`, which carries the raw `tlsMode: Option[JsValue]`. That is what D3 needs at
    D4.2 and at D4.3.
  - `AssistantPatchSetGate.unverified` (l.29-36) is the right place for the D4.3 check. It already runs before
    `preview`.
  - `AssistantService.scala:68-80` builds the executor with `UserTypedHosts.from(history, message)`, which is where D1
    adds the consent value.
  - Every test construction site (`AssistantToolExecutorSupport`, `AssistantStandingsFixture`,
    `ProposalRestPaginationCarryoverSpec`, `WorkspaceSharedDashboardsSpec`, `AssistantToolExecutorRemoteErrorCapSpec`)
    compiles unchanged with a defaulted `tlsConsent = false`, which fails closed.
- **The user-text selection (D1) matches the code.** `UserTypedHosts.from` (l.22-25) selects the `Text` blocks of
  user-role turns plus the message. Factoring it out as `UserOwnText` is behaviour-preserving, and task 2.1 keeps
  `UserTypedHostsSpec` green.
- **The warning wording (D5).** `shared-test-fixtures/sql-tls/warning.json` exists. No backend constant holds it (I
  found no backend `main` reference), so D5's fallback applies: the meaning is stated once in `AssistantTlsConsent`.
  D5 and the spec phrase the meaning the same way as the warning.
- **AC tracing.**
  - AC1 is covered by D6 and task 2.7.
  - AC2 is covered by D1-D4 and tasks 2.2-2.6, enforced in code at all four paths.
  - AC3 is covered by D5, D6 and task 2.4. D7 states that the proof is at the tool-result and prompt level only.
  - AC4 is covered by D7 and tasks 1.1 and 3.1 (both cases, red first, with named mutations).
  - Nothing is out of scope that should be in, and no task goes beyond the ACs.

### Verdict: CONFIRM

The round-1 defects are fixed in the design, not reworded. The remaining items below are wording or precision nits.
None of them can fail open, and none blocks implementation.

### Non-blocking notes

- **Spec scenario vs D4.2 ordering.** The spec scenario "The user did not ask and the model tests insecure" says "a
  later proposal with that config is rejected as unverified". Under D4.2 the consent check runs first, so that later
  proposal gets the consent refusal, not the "call test_connection" message. The test should assert that the proposal
  is refused and nothing is captured. It should not assert the unverified text. Optionally, reword the scenario to "is
  refused".
- **Bound the D2 verb window.** "Within a few words" is left open. Pick a fixed window (for example, at most 3
  intervening words). Also add a negative row such as "disable the warning about TLS verification", or explain why the
  window excludes it. The risk is low, because it needs the user's own words, but the table is the contract.
- **propose_patch_set schema.** The patch-set tool schema describes pipeline-create bodies free-form and does not
  embed the sql root description, so it will not list `tlsMode`. This is consistent with D6 and AC1, because the gate
  still covers that path in code. Note it in the evidence, so the final gate does not read it as a missed schema.
- **Golden spec header.** The `AssistantProposalToolSchemasGoldenSpec` header still says the fixture is generated
  "from the base tree". Consider adding one line saying that an intended schema change regenerates it from HEAD, so
  the next reader does not revert the fixture.
- **tasks.md** has an empty "Standing Constraints" heading. Fill it from the driver brief or remove it.
