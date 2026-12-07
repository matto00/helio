## Context

See proposal.md (Why). Current state on main (b4a3078c8):

- `SqlSourceConfigPayload.tlsMode: Option[JsValue]` (`SourceConfigPayloads.scala:22`); absent/`null` means `verify`,
  `SqlTlsMode.parse` accepts exactly `"verify"`/`"insecure"`, anything else is a `400` on write paths.
- `SqlTls.RefusedMessage` (`SqlTls.scala:59`) is the one curated, value-free TLS refusal text; it names `tlsMode` and
  `"insecure"`.
- `AssistantToolExecutor` (376 lines) dispatches 7 tools; `executeTestConnection` decodes `sql` into
  `SqlSourceConfigPayload`, runs `AssistantConnectionGate.checkSql` through `admitted`, then `sourceService.testSql`,
  recording `VerifiedConfig.Sql(config)` on `ok = true`. `requireVerifiedInlineRoot` gates `propose_pipeline`/
  `propose_combined` inline roots by whole-config equality; `AssistantPatchSetGate.firstUnverifiedRoot` does the same
  for `propose_patch_set` pipeline-create inline roots before `preview`.
- `UserTypedHosts.from(history, message)` (HEL-1862 D5) already selects exactly the user's own text: `Text` blocks of
  user-role turns plus the message being sent; tool results, assistant turns and web-search results never count.
  `AssistantService.converse` computes it once before the tool loop and passes it to the executor (line 78).
- A patch-set `dataSource` update is decoded name-only (`PatchSetProtocol.dataSourceNameOnly`, HEL-1907 D1): a config
  key refuses the patch-set. There is no other assistant tool that edits a stored source's config.

## Goals / Non-Goals

Goals: a deterministic, code-enforced consent check covering every assistant path that can carry a SQL `tlsMode`;
schema/prompt/tool-result text that makes the model ask with the meaning of `insecure`.
Non-goals: the HEL-2007 preview host gate; any SQL driver/pool file (HEL-2000); any UI.

## Decisions

### D1. Consent lives in one new object, computed once per turn like typed hosts

New `AssistantTlsConsent` (services/assistant) with `given(history, message): Boolean` and `check(config,
consent): Either[String, Unit]`, plus the refusal and ask-the-user texts as constants. `AssistantService.converse`
computes `given` next to `UserTypedHosts.from` and passes a new executor constructor parameter `tlsConsent: Boolean =
false` (fail closed: a construction site that wires nothing refuses insecure). The user-text selection reuses the same
rule as `UserTypedHosts` — factor the selection into a shared `private[assistant]` helper (e.g.
`UserOwnText.texts(history, message)`) used by both, so the two notions of "the user's own messages" cannot drift.
Alternative rejected: re-deriving from `history` inside each tool call (repeated work, and a second selection rule).

### D2. "Asked" is an explicit, affirmative phrase, never a host mention or a bare yes

Per text block (lower-cased, curly apostrophes normalised), split into sentences (`.`, `!`, `?`, newline). Fail
closed (false negatives are acceptable): if ANY sentence of the block carries a negation or refusal word, the whole
block never counts, so a later retraction ("Use insecure... NOT") voids an earlier instruction. The words: `not`,
`no`, `never`, `nope`, `cannot`, `avoid`, `refuse(d|s)`, `stop`, `against`, `without`, `disagree`, `kidding`, `jk`,
`scratch`, any `n't` contraction, and the apostrophe-less `dont`, `cant`, `wont`, `shouldnt`, `wouldnt`, `mustnt`,
`didnt`, `doesnt`, `isnt`, `arent`, `wasnt`, `werent`, `couldnt`, `neednt`, `havent`, `hasnt`, `hadnt`, `aint`.
Otherwise the block counts when either (1) the WHOLE block, after optional lead-ins, is `insecure` (the reply D5
requests; a one-word "Insecure." sentence inside a longer block never counts), or (2) some sentence containing no `?`
anywhere STARTS, after optional lead-ins, with an instruction form. Lead-ins: `please`, `ok`, `okay`, `yes`, `sure`,
`fine`, `then`, `just`, `go ahead and`. Instruction forms: `use insecure`, `set (it|tlsMode|the source|this
source|tls mode) to insecure`, `tlsMode[:=] insecure`, `insecure is (fine|ok|okay)`, `go with insecure`, and a verb in
{turn off, switch off, disable, skip, bypass} then at most 2 words, then {tls, ssl, certificate, cert} `verif*`.
Anchoring means reported, descriptive or conditional uses ("we used to use insecure", "if you skip TLS
verification", "disable the warning about TLS verification") never count.

The spec scenarios and the D7 table are the contract. Rejected: an affirmative "yes" after the assistant's question
(model-authored, so an injection could fabricate the context it answers); a UI consent control (beyond the ticket).

### D3. What counts as a downgrade: anything other than absent, null or "verify"

`check` refuses when `tlsMode` is present, not `JsNull`, and not exactly `JsString("verify")` — so `"insecure"`,
`"INSECURE"`, `false` and any other value are refused without consent (fail closed; the service would 400 the
malformed ones anyway, but the gate must not depend on that). With consent, `check` admits and the existing validation
applies unchanged.

### D4. Call sites (every SQL-config-bearing assistant path)

1. `test_connection` `sql`: run `check` BEFORE `admitted(checkSql…)`, so a refusal makes no host lookup, no saved-host
   load and no connection, and records nothing in `verifiedConfigs`.
2. `propose_pipeline` / `propose_combined`: in `requireVerifiedInlineRoot`'s `sql` branch, run `check` first and return
   its refusal (prefixed `<tool>: roots[i]:`) before the verified check.
3. `propose_patch_set`: `AssistantPatchSetGate` gains the consent flag; for an inline `sql` root of a pipeline create
   edit it returns the refusal before the unverified check (both run before `preview`).
4. Patch-set `dataSource` update: already name-only; pin it with a test (a patch with `config.tlsMode` is refused), no
   code change.

### D5. After a TLS refusal: augment the tool result, do not replace it

On the executor path a TLS refusal is always `Right(TestConnectionResponse(ok = false, error =
Some(SqlTls.RefusedMessage)))`, never a `Left`: `SourceInferTestOps.testSql` (l.57-61) runs `ConnectionTest.run`, which
maps `Left(err)` to `ok = false` (`ConnectionTest.scala:33-36`), and `SqlConnectionProbe.test` maps
`SqlTlsRefusedException` to `SqlTls.RefusedMessage` (`SqlConnectionProbe.scala:33-35`). (The HEL-1964 422 is the HTTP
route's shape, not this path.) Detection is equality of `error` with `SqlTls.RefusedMessage`. The tool result stays a
NON-error `Right` (as today, so it never counts against the HEL-1637 failure budget,
`AssistantStopMessages.failureBudget`): the response JSON object keeps `ok` and `error` unchanged and gains one extra
field, `assistantInstruction` = `AssistantTlsConsent.AskUserInstruction` (built in `AssistantTlsConsent`, not inline in
the executor): explain the refusal; `insecure` means the connection is encrypted only when
the server offers TLS and the certificate is never verified, so the password and data can be read or changed in
transit; ask whether to turn verification off for this source and to reply with the word `insecure` to confirm; never
set it unless the user asked. The meaning text reuses the user-facing warning wording from
`shared-test-fixtures/sql-tls/warning.json` where a backend constant exists; otherwise it is stated once in
`AssistantTlsConsent`.

### D6. Schemas, golden file and prompt

Add `tlsMode?` to the `sql {…}` description in `AssistantProposalToolSchemas` (test_connection) and
`AssistantProposalPipelineSchemas` (inline roots): "tlsMode?: "verify" (default) | "insecure" — never send insecure
unless the user asked for it in their own message". Regenerate the golden JSON through the existing golden spec's
procedure. Add one rule to `AssistantSystemPrompt`'s test_connection paragraph. Keep the existing sql example
unchanged (no tlsMode), so default stays `verify`.

Golden file: this change is an INTENDED schema change, so the golden file is regenerated from this branch's HEAD
(not the base tree the `AssistantProposalToolSchemasGoldenSpec` header describes for drift checks) with
`HELIO_GOLDEN_WRITE` set, then `npx prettier --write` on the file. The reviewed fixture diff must contain only the
`tlsMode` description text in `test_connection`, `propose_pipeline` and `propose_combined`.

### D7. Tests (red first, scripted transport, no key)

- `AssistantTlsConsentSpec` (unit): the positive/negative phrase table. Positive: "insecure" (whole message), "use
  insecure", "set tlsMode to insecure", "turn off TLS verification for it". Negative: "yes", "ok go ahead", "is insecure
  safe?", "don't use insecure", "never turn off verification", "Insecure connections are not allowed here.", "That
  sounds insecure.", "We can't skip certificate verification.", "I'm worried the old setup was insecure.", a pasted
  copy of `SqlTls.RefusedMessage`, a bare host/URL, and texts that appear only in assistant turns, `ToolResult` blocks
  and web-search results.
- `AssistantTlsInsecureConsentSpec` (converse end to end, `AssistantServiceTestSupport`, scripted transport):
  not asked → `test_connection` insecure refused with `testSql` never called, `propose_pipeline`/`propose_combined`/
  `propose_patch_set` insecure refused with nothing captured or previewed, `"INSECURE"` and `false` refused; asked →
  `testSql` called with `insecure` and the proposal accepted; a verify TLS refusal (the mock returns exactly
  `Right(TestConnectionResponse(ok = false, error = Some(SqlTls.RefusedMessage)))`, never a `Left`) → the tool result is
  non-error, keeps `ok`/`error`, and carries `assistantInstruction` with the ask and the meaning of `insecure`; a
  patch-set dataSource update with `config.tlsMode` refused.
- Each gate gets a named mutation shown red: remove each `check` call site; make `given` always true; drop the
  `assistantInstruction` append.
- Schema/golden and prompt specs updated (`AssistantProposalToolSchemasGoldenSpec`, `AssistantProposalToolSchemasSpec`
  where it exists, `AssistantSystemPromptSpec`).
- AC3 ("the assistant asks the user") is proven at the tool-result and system-prompt level only; a scripted transport
  cannot prove live model behaviour, and the evidence says so.

## Risks / Trade-offs

- [Phrase heuristic] → fail closed; the assistant asks for the word `insecure`. Accepted residual: an unlisted
  retraction ("Use insecure. Nevermind.") still counts, since it needs the user's own downgrade instruction.
- [Consent is conversation-wide, not per source] → the ticket's own wording ("in this conversation"); owner sees the
  existing warning on every insecure source. Recorded as a Planner Note, not escalated.
- [Executor file at 376 lines] → logic lives in `AssistantTlsConsent`; call-site edits only. If it passes ~400, split
  the SQL test_connection branch out in this PR.
- [HEL-2007 touches the same patch-set gate area] → keep edits to `AssistantPatchSetGate` minimal and additive.

## Planner Notes

- Self-approved: phrase-based consent (D2), conversation-wide scope, no UI control. All within the ticket's "explicitly
  asked for it in this conversation". The driver brief anticipated "an explicit phrase, not a host mention".
- Refinement surface (`RefinementService`, `POST /api/refinements`): OUT OF SCOPE for this change. It is a separate
  model-authored surface whose patch-set `pipeline` create can carry an inline `sqlConfig` with `tlsMode: "insecure"`
  that preview dry-runs. The owner rule and this ticket name the workspace assistant, and the driver brief assigns the
  refinement preview gate to HEL-2007 ("do not take it on"). The orchestrator raises a follow-up triage at Delivery to
  add the `tlsMode` consent rule to the refinement surface (fold into HEL-2007 or standalone); `AssistantTlsConsent`
  is written so that surface can reuse `check` with its own conversation's user text.
- Known residual: text the user pastes (third-party content) is still the user's own message and can count as
  consent if it contains an instruction form. Inherent to "the user's own words"; not escalated.
