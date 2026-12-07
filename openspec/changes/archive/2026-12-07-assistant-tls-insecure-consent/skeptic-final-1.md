## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `0b5af382da402e5610496b0e86a2184e3e1cc3f7`. The base was resolved live with `resolve-review-base.sh`
as `378def496` (origin/main tip, an ancestor of HEAD). The change is backend-only, so no servers were started and
there is no UI step.

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=bug/assistant-tls-insecure-consent/HEL-2011`.
- **AC1 (schemas list tlsMode):** `AssistantProposalPipelineSchemas.SqlTlsModeDoc` is defined once and interpolated
  into the `test_connection` config description (`AssistantProposalToolSchemas.scala`) and the inline sql root
  description. It reads `tlsMode?: "verify" (default) | "insecure" - never send insecure unless the user asked...`.
  The golden JSON changed in the same three tool entries, and `AssistantProposalToolSchemasGoldenSpec` passes.
- **AC2 (enforced in code):** `AssistantTlsConsent.check` refuses any `tlsMode` that is not absent, `null` or
  exactly `"verify"` unless consent is true. `"INSECURE"`, `false` and numbers are refused too. I enumerated the
  executor's tools (`AssistantToolExecutor.scala:113-119`). The only tools that can carry a SQL config are
  `test_connection`, `propose_pipeline` and `propose_combined` (through the shared `requireVerifiedInlineRoot`), and
  `propose_patch_set` (through `AssistantPatchSetGate.firstRefusedRoot`). All four are gated, and the consent check
  runs before the host gate, the connection and the preview fetch. The executor's `tlsConsent` parameter defaults to
  `false`, so a construction site that wires nothing fails closed. Consent is computed once in
  `AssistantService.converse`, before the loop, from `UserOwnText.texts`. That helper takes only user-role `Text`
  blocks plus the new message. It excludes tool results, assistant turns and web search, and `UserTypedHosts` now
  shares it. The frontend sends `message` verbatim (`assistantConversationsService.ts`).
- **Alternative downgrade routes checked:** I found none.
  - A type spelled "SQL" is rejected, because `DataSourceKind.canonicalize` maps only static to dataset.
  - The JDBC database name is validated whole-string (`SqlConnectorDriver.databasePattern`), so `?sslmode=` cannot
    be smuggled into the URL.
  - A patch-set `dataSource` update that carries config stays refused. A test pins this.
- **AC3 (asks the user):** after a `verify` test refused with exactly `SqlTls.RefusedMessage`, `withAskInstruction`
  adds `assistantInstruction` to the non-error result. That instruction states what insecure means, asks the
  question and requests the reply word `insecure`. The system prompt states the same rule. A scripted transport can
  prove this only at the tool-result and prompt level, as design D7 says.
- **AC4 (both cases tested):** `AssistantTlsInsecureConsentSpec` drives `AssistantService.converse` end to end with
  a scripted `FakeToolTransport`, so the `converse` wiring is covered. It covers refusals on every path, the consent
  path, an earlier-turn request and the ask instruction, and it uses Mockito `verify` counts to show nothing
  connects or previews.
- **Gates I re-ran myself:**
  - I ran `nice -n 19 sbt -J-Xmx3g "testOnly ..."` on the 8 affected suites (both new specs, the SystemPrompt,
    ToolSchemas, ToolSchemasGolden, ToolExecutorGate, ToolExecutor and UserTypedHosts specs). Result: 175 tests
    succeeded, 0 failed. No compile warning names a touched file.
  - `npm run check:scala-quality`: clean. `AssistantToolExecutor.scala` grew from 376 to 388 lines (387 by `wc`),
    under the ~400 limit. The other touched files that are over the 250 soft budget were already over it before
    this PR.
  - `check:openspec`, `check:spec-structure`, `check:no-credential-leak` and `prettier --check` on the change dir
    all passed.
  - I found no lint, scan or file-length finding caused by this PR.
- **Adversarial consent probe:** I ported the regex logic to a throwaway Node script
  (`/home/matt/Development/helio/.concertino/scratch/HEL-2011/skeptic-probe.mjs`, outside the worktree).
  - Correctly refused: "yes", "is insecure safe?", "That sounds insecure.", "Should we use insecure",
    "skip verification" and "insecure is ok?".
  - Refused, an accepted false negative: `set tlsMode to "insecure"` (quoted).
  - Counted, as intended: "insecure", "use insecure for this database".
  - Counted, residual false positives (see notes): "use insecure or keep verify, which is safer", "Disable TLS
    verification - what are the risks", "Skip the TLS verification explanation, just tell me what failed", and "Turn
    off the TLS verification warning".

### Verdict: CONFIRM

All four ACs trace to code and passing tests. Every assistant path that can carry a SQL config is gated in code and
fails closed. The consent signal comes only from the user's own text. The residual false positives below need two
things to happen at once: the user types one of those phrasings, and the model disobeys both the tool description
and the system prompt. Design D2 and its Risks section accept a phrase heuristic, so I judge these a
tightening follow-up, not a ship blocker.

### Non-blocking notes

- **Follow-up candidate: tighten the consent heuristic.** The rule treats a sentence as a question only if it
  contains `?`, and `verif\w*` has no anchor after it. Two kinds of sentence therefore count as consent:
  - a question with no `?` that opens with an instruction form ("use insecure or keep verify, which is safer");
  - a phrase where the verification noun is followed by another noun ("turn off the TLS verification warning").

  The spec says that "a sentence phrased as a question" never counts. Possible fixes:
  - Require the instruction form to end the sentence, or be followed only by a short scope tail ("for this/that/the
    X database/source/it").
  - Treat interrogatives ("which", "what", "how", "whether", "safer", "risks") as question markers.
- Consent is conversation-wide and is not revoked by a later message that has no negation word ("Use insecure.
  Nevermind."). Design Risks records this as accepted.
- The refinement surface (`POST /api/refinements`) is still ungated for `tlsMode`. The planner notes say it is
  deferred to a HEL-2007/follow-up triage, so the orchestrator should raise it at Delivery.
