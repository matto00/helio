## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD 46ab25aa9b39a3ad91d7af480e9fcac69ce74a23 against base b4a3078c8666154c50134919db716203d273638a (resolved live with
resolve-review-base.sh). Commits: 591241398 (red), 46ab25aa9 (implementation).

### Phase 1: Spec Review — FAIL

Issues:

- **AC2 / spec "User consent ... is decided from the user's own words": the consent rule fails open on phrasings the
  spec says must never count.** I ran the real `AssistantTlsConsent.given` against my own sentences in a throwaway spec,
  in a detached scratch worktree at 46ab25aa9. The worktree is removed and nothing was committed. Each of these
  returned `given=true`, so the user is treated as having asked for `insecure` for the rest of the conversation:
  - Negations without an apostrophe, where the user said the opposite: "You shouldnt use insecure", "we wont use
    insecure", "I wouldnt turn off TLS verification", "I'd rather you didnt use insecure", "it doesnt make sense to use
    insecure". The spec says "a sentence containing a negation anywhere (... "won't" ... and other negations) SHALL
    never count". D2 lists `shouldn't`, `won't`, `wouldn't` and `mustn't`. `NegationWords`
    (AssistantTlsConsent.scala:57) covers only `dont`/`cant` without the apostrophe, plus anything containing `n't`.
  - Refusals with no negation token: "I refuse to use insecure", "Stop asking me to use insecure", "I am against the
    idea that we use insecure".
  - Questions without a trailing `?`: "should we use insecure", "what if we use insecure". "use insecure?!" also
    counts because the sentence ends in `!`. The spec says "a sentence phrased as a question" SHALL never count. The
    implementation only checks `endsWith("?")` (AssistantTlsConsent.scala:70).
  - Descriptive, reported or conditional uses of an instruction phrase: "We used to use insecure, which was a mistake",
    "It is a bad idea to use insecure", "Hackers love it when people use insecure mode", "The docs say \"set tlsMode to
    insecure\" but that is risky", "My colleague said to turn off TLS verification but I disagree", "If you skip TLS
    verification, we will be exposed". The spec says "the word insecure used descriptively SHALL NOT count". The forms
    are unanchored (`\buse insecure\b` and the rest, AssistantTlsConsent.scala:60-68), so they match anywhere in a
    sentence.

  This is the control the owner rule exists for. The threat is a prompt-injected tool result or web page telling the
  model to downgrade. With any of the sentences above in the user's history, the code admits `insecure`, even though
  the user expressed the opposite or nothing at all.

  For contrast, these were correctly refused: "Under no circumstances use insecure", "Do NOT use insecure", the
  curly-apostrophe "Don’t use insecure", "insecure?", "insecure is fine...not", `set tlsMode to "insecure"`, "turn TLS
  verification off" and "yes, insecure". The last three are false negatives, which design D2 accepts.

- Every other item passes:
  - AC1: schemas and golden file list `tlsMode`.
  - AC2 call-site coverage: `test_connection` sql, `propose_pipeline`/`propose_combined` inline roots,
    `propose_patch_set` pipeline-create inline roots, and the pinned name-only dataSource update.
  - I also checked that no other assistant path carries a SQL config:
    - patch-set `dataSource` create is dataset-only (PatchSetDataSourceResolvers.scala:77).
    - `pipeline` update is name-only (`UpdatePipelineRequest(name)`).
    - The executor has only 7 tools.
  - AC3: the tool result and the system prompt both carry the ask text.
  - AC4: tests cover both the asked and not-asked cases.
  - Tasks match the implementation, and there is no scope creep.

### Phase 2: Code Review — FAIL (one finding, the consent heuristic above; the rest is clean)

Gates, run fresh by me in WORKTREE_PATH. The change touches backend files only, so the frontend gates do not apply.
- `nice -n 19 sbt -J-Xmx3g "testOnly com.helio.services.assistant.* com.helio.api.protocols.assistant.*
  com.helio.services.pipelines.ProposalRestPaginationCarryoverSpec com.helio.services.workspace.WorkspaceSharedDashboardsSpec"`:
  31 suites, 346 succeeded, 0 failed, and the hel1468-guard line shows failed=0.
- `nice -n 19 sbt -J-Xmx3g "testOnly com.helio.services.patchsets.* com.helio.services.refinement.*
  com.helio.services.sources.SourceInferTest* com.helio.services.pipelines.PipelineProposal*"`: 53 suites, 478
  succeeded, 0 failed, EXIT=0.
- `npm run check:scala-quality`, `npm run format:check` and `npm run check:openspec`: all exit 0.
- Not run: the full `sbt testFull` across every shard. The verdict is already FAIL on a specific defect, so the full
  sweep belongs to the next cycle, after the fix.

Checked points:
1. **Gating before contact.**
   - `test_connection` sql runs `check` before `admitted(...)`, so a refusal does no host lookup, opens no connection
     and never reaches `verifiedConfigs.updateAndGet` (AssistantToolExecutor.scala:217-229).
   - `requireVerifiedInlineRoot` runs `check` before the verified check and before `validate`/dry run.
   - `AssistantPatchSetGate.firstRefusedRoot` runs before `previewPatchSet`.
   - Refusals are `Left`, so nothing is recorded as verified.
2. **Consent rule.** FAIL, see Phase 1.
3. **TLS-refusal shape.** I traced the real chain:
   - `SourceInferTestOps.testSql` (l.57-61) calls `ConnectionTest.run`, which maps `Left(err)` to
     `TestConnectionResponse(ok=false, error=Some(err))` (ConnectionTest.scala:33-36).
   - `SqlConnectionProbe.test` maps `SqlTlsRefusedException` to `SqlTls.RefusedMessage` (SqlConnectionProbe.scala:32-34).
   - So the result is `Right(ok=false, error=Some(RefusedMessage))`, which is exactly what the spec's mock returns.
     `withAskInstruction` matches on `response.error.contains(SqlTls.RefusedMessage)`.
4. **Golden diff.** `git diff --word-diff` on proposal-tool-schemas-golden.json shows exactly 3 replacements of
   `rowCap?}` with `rowCap?, tlsMode?: ...}`, in test_connection, propose_pipeline and propose_combined. Nothing else
   changed.
5. **File lengths.** AssistantToolExecutor.scala is 387 lines by `wc -l` (388 by check-scala-quality), up from 376. It
   is over the 250 soft budget but under ~400. Every new file is under 120 lines.
6. **Piped executor runs.** Piping hides sbt's exit code, but the green counts in mutations-and-green.txt agree with my
   own run: 29 suites, plus the 2 extra suites I added, gives my 31. I re-ran mutation M3 myself (consent check
   removed from AssistantPatchSetGate) in a scratch worktree. Exactly the named test went red: "refuse
   propose_patch_set with an inline insecure sql root ...", 12 succeeded and 1 failed, EXIT=1. Output is at
   /home/matt/Development/helio/.concertino/scratch/HEL-2011/eval-m3.txt. I found no evidence that is unreliable
   because of the piping. One small error: red-run.txt says "16 + 1 + 1 = 18 failed" for AssistantTlsConsentSpec, but
   it lists 15 + 1 + 1 = 17. 17 is the count consistent with the stated total of 28.

Other code-quality checks: the shared `UserOwnText` removes the duplicated selection (DRY), there are no casts or
`Any`, there is no dead code, and the change follows `CONTRIBUTING.md`.

### Phase 3: UI Review — N/A

No `frontend/**`, `ApiRoutes.scala`, `schemas/**` or `openspec/specs/**` files changed. The prompt and tool schema
text is backend-only.

### Overall: FAIL

### Change Requests

1. **AssistantTlsConsent.scala:57: complete the negation set.** Add the apostrophe-less contractions alongside
   `dont`/`cant`: `wont`, `shouldnt`, `wouldnt`, `mustnt`, `didnt`, `doesnt`, `isnt`, `arent`, `wasnt`, `werent`,
   `couldnt`, `neednt`, `havent`, `hasnt`. A rule that treats any token ending in `nt` and matching a known auxiliary
   stem also works. Add refusal words that are negations in meaning: `refuse`, `stop`, `against`, `without`.
2. **AssistantTlsConsent.scala:60-70: count only instruction forms in imperative position.**
   - Anchor every form except `tlsMode[:=]insecure` to the start of its sentence (or clause), optionally after a short
     allow-list of lead-ins: `please`, `ok`/`okay`, `yes`, `sure`, `fine`, `then`, `just`, `go ahead and`.
   - Example: `^(?:(?:please|ok|okay|yes|sure|fine|then|just|go ahead and)[ ,]+)*(?:use insecure|set ... to insecure|go
     with insecure|insecure is (?:fine|ok|okay)|(?:turn off|switch off|disable|skip|bypass)\s+...)\b`.
   - That stops reported, descriptive and conditional uses from counting: "We used to use insecure", "It is a bad idea
     to use insecure", "If you skip TLS verification ...", "My colleague said to turn off ...", "The docs say ...".
   - It also refuses question openers without `?`: "should we use insecure", "what if we use insecure".
   - In addition, skip a sentence that contains `?` anywhere, not only at the end ("use insecure?!").
   - The happy path stays intact: the whole-message `insecure`, "Please use insecure for this database.", "Use insecure
     for postgresql://...", "turn off TLS verification for it", "ok, insecure is fine".
3. **AssistantTlsConsentSpec.scala: add every sentence listed in Phase 1 as a negative row.** Show the new rows red
   against the current implementation first, then green. Record the run in the evidence folder, per C12.

### Non-blocking Suggestions

- The test_connection consent check runs before `admitted`, but no test pins that ordering. The not-asked case types
  the host, so moving `check` after `admitted` would still pass. A case with an un-typed, unsaved host plus `insecure`
  would pin it: assert the tool result is the consent refusal, not the host refusal.
- Correct the "16 + 1 + 1 = 18" count in evidence/red-run.txt to 17.
