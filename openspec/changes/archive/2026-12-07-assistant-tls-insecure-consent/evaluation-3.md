## Evaluation Report — Cycle 3 (evaluation-3.md)

Reviewed HEAD a2e5663d6a46699b71f9881ac2adc405b9c9b66a against base b4a3078c8666154c50134919db716203d273638a (resolved
live with resolve-review-base.sh). This cycle adds two commits: 3fd84a50e (red, 7 new rows) and a2e5663d6 (the fix).

The backend diff since 3a54c76ee touches only `AssistantTlsConsent.scala` and `AssistantTlsConsentSpec.scala`. The rest
of the diff is `design.md` (one D2 bullet), `evaluation-2.md` and two evidence files. A targeted test run is therefore
enough on top of the cycle-2 full `testFull` at 3a54c76ee.

### Phase 1: Spec Review — FAIL (planning artifacts only)

**Cycle-2 change request: fixed.** The bare word `insecure` now counts only when it is the whole text block
(`WholeMessage`, after the lead-ins). The hardening I suggested is in: a negation or refusal word in any sentence voids
the whole block, and `disagree`, `kidding`, `jk` and `scratch` are now refusal words.

**Fresh re-attack.** I wrote new sentences of my own and ran them through the real `AssistantTlsConsent.given` at
a2e5663d6. This was a throwaway spec in a detached scratch worktree; the worktree is removed and nothing was committed.

Correctly refused now:
- "insecure!!", "Insecure?" and "insecure, obviously"
- "Insecure. Like the old one."
- `insecure` followed by a newline, then "that's how I'd describe the old box"
- "Turn off TLS verification? Sure."
- `"insecure"` and `'insecure'` (quoted)
- A ToolResult-only "insecure", and an assistant-only "insecure"

**Happy path: intact.** All 24 phrasings return `true`:
- "insecure", " Insecure ", "INSECURE", "insecure.", "insecure!", "ok insecure", "yes insecure", "Yes, insecure"
- "Use insecure for this database.", "Please use insecure.", "Thanks. Use insecure for it."
- "set tlsMode to insecure", "tlsMode: insecure", "tlsMode=insecure"
- "insecure is fine", "ok, insecure is fine", "Go with insecure"
- "Turn off TLS verification for it.", "Go ahead and turn off TLS verification for it", "Skip certificate verification
  please", "Disable SSL verification for the source", "Bypass the cert verification"
- "Yes, please just use insecure for it"
- the URL form

The intended ask flow also counts: an earlier user turn of exactly "insecure", following the assistant's TLS question.

Two new false negatives come from the block-void rule: "It doesn't connect. Just use insecure." and "I can't get it
working. Use insecure." both return `false`. This is acceptable. It fails closed (design D2), and the ask instruction
tells the user to reply with the single word `insecure`, which always counts.

**Residual.** These still return `true`. They are not blocking because they are the same class design D2 accepts: an
imperative downgrade phrase at the start of a sentence, in the user's own words, with a retraction that uses no word
from the list.
- "Use insecure. Actually, keep verify."
- "Use insecure. On second thought, verify is better."
- "Use insecure. Nevermind." / "Forget it." / "Cancel that." / "Wait."
- "Use insecure, I'm joking" and "Use insecure haha"
- "Insecure is fine for them but we keep verify"
- "Use insecure for staging only, prod must verify"
- "set this source to insecure later maybe"

The prompt-injection surfaces still cannot reach consent: tool results, assistant turns and web search.

**Planning artifacts do not reflect the final behaviour (FAIL item).** Design D2 (design.md:40-46) still describes the
cycle-1 rule: "A sentence ending in `?` is skipped. A sentence with a negation token ANYWHERE in it is skipped". The
code now does the following, and D2 states none of it:
- skips a sentence containing `?` anywhere;
- voids the whole text block when any sentence carries a negation or refusal word;
- anchors every instruction form to the start of the sentence, after the `please|ok|okay|yes|sure|fine|then|just|go
  ahead and` lead-ins;
- treats refusal words (`refuse`, `stop`, `against`, `without`, `disagree`, `kidding`, `jk`, `scratch`) and
  apostrophe-less contractions as negations.

The spec itself stays satisfied, because the implementation is stricter than the spec.

### Phase 2: Code Review — FAIL (one lint finding)

**Gates, run fresh in WORKTREE_PATH with the lane DB exported.**
- `nice -n 19 sbt -J-Xmx3g "testOnly com.helio.services.assistant.* com.helio.api.protocols.assistant.*
  com.helio.services.patchsets.*"`: unpiped and unredirected. 78 suites, 800 succeeded, 0 failed, hel1468-guard
  failed=0, EXIT=0.
- `npm run check:scala-quality`, `npm run format:check` and `npm run check:openspec`: all exit 0.
- AssistantTlsConsent.scala is 95 lines. AssistantToolExecutor.scala is unchanged at 387.

**The "1 deprecation (since 2.13.7)" is introduced by this PR.**
- I compiled a2e5663d6 with `-deprecation`, in the same throwaway worktree. It reports:
  `AssistantTlsConsent.scala:36:7: Wrap `given` in backticks to use it as an identifier, it will become a keyword in Scala 3. [quickfixable]`
- That is Scala 2.13.7's deprecation of identifiers that become Scala 3 keywords.
- The method `def given(history, message)` is new in this PR. The red scaffold 591241398 added it and 46ab25aa9 kept it.
- The only other warning of this kind in main sources is pre-existing and untouched: `def enum` in
  `UserPreferenceRepository.scala:87`.
- The PR has one production call site: `AssistantService.scala:81`. The spec call sites do not warn.
- Under the driver brief's fix-in-PR rule, this lint finding is fixed in this PR.

**Evidence check.** The cycle-3 red and green files agree with my run:
- red: 7 rows fail against 3a54c76ee;
- green: 78/78 and 345/345;
- mutation: forcing `given` to true turns 41 rows red.

### Phase 3: UI Review — N/A

Backend only.

### Overall: FAIL

### Change Requests

1. **Rename `AssistantTlsConsent.given` so the PR adds no deprecation warning.**
   - Rename it to a non-keyword name, for example `askedForInsecure(history, message)`.
   - Update the definition at `AssistantTlsConsent.scala:36`, the call at `AssistantService.scala:81`, every call in
     `AssistantTlsConsentSpec.scala`, and the mutation description in the evidence.
   - Backticks would silence the warning, but a rename is cleaner and keeps Scala 3 callers simple.
   - Verify by compiling with `-deprecation`: no warning may name `AssistantTlsConsent`.
2. **Bring design D2 (design.md:40-50) in line with the code.** It should say that:
   - a sentence containing `?` anywhere is skipped;
   - a negation or refusal word in ANY sentence voids the whole text block (list the refusal words and the
     apostrophe-less contractions);
   - the instruction forms are anchored to the start of the sentence after the lead-ins (name them);
   - the bare word counts only as the whole block.

   Optionally, record the accepted residual (a retraction that uses no listed word, such as "Use insecure. Nevermind.")
   in Risks.

### Non-blocking Suggestions

- Add `nevermind`, `forget`, `cancel`, `actually` and `joking` to the refusal words. Each is fail-closed, so a false
  negative is the worst outcome. This would cover the residual rows above. It is not required by the spec.

### Critical Path (final cycle: CYCLE 3 = EXECUTION_CYCLES 3)

The consent gate itself is sound. Every SQL-carrying assistant path is gated before contact. The TLS-refusal tool
result keeps the real `Right(ok=false)` shape. The golden diff contains only `tlsMode` text. The full backend suite
passed at 3a54c76ee, and the targeted suites pass at a2e5663d6.

Two small, mechanical items remain:
- (1) the Scala-3-keyword deprecation from `def given`, fixed by a rename across 3 files;
- (2) design D2 text that predates the cycle-2 and cycle-3 rule changes.

Neither changes behaviour. Recommendation for the human: allow one narrow extra round (C6: "one extra round only for a
narrow, named defect") limited to these two items. Re-verify with a `-deprecation` compile, a targeted run of the
assistant packages, and a read of D2. Do not reopen the consent heuristic.
