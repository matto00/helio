## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `cfc8fe41dd66bd22a972ff64ee8fee5a5994b9fb` against the live base `7c81adeb023e0e78b4cc14ff62dfa4a178570282`
(resolved by `resolve-review-base.sh`).

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` gave `READY ambient=/home/matt/Development/helio branch=bug/assistant-tls-consent-tightening/HEL-2016`.
- **Diff scope:** `git diff --stat 7c81adeb0...HEAD`. Production code is `AssistantTlsConsent.scala` (66 lines) and the new
  `AssistantTlsConsentRule.scala` (157 lines). Tests are `AssistantTlsConsentSpec.scala` (360 lines) and the new
  `AssistantTlsConsentShortFollowUpSpec.scala` (122 lines). All four files are under ~400 lines. The rest of the diff is
  openspec artifacts. No pre-existing test row was removed: the only `-` lines in the test diff are the old two-line class
  scaladoc.
- **Merges from main:** `git diff --name-only d47f7a1e1 cfc8fe41d` touches no assistant, patchsets, UserOwnText or TLS
  file. The backend changes are preferences/canvas, read pools and migration V156, so nothing interacts with this change.
- **Red first:** test-and-evidence commits come before each rule commit: 9648c1ea7 before c52e05433, f3b02b60e before
  6f6c0f544, and 42861bee2 before d47f7a1e1. Each red commit's `--stat` touches only specs and openspec files.
- **The six suites on THIS head:** `nice -n 19 sbt -J-Xmx3g "testOnly ...AssistantTlsConsentSpec
  ...AssistantTlsConsentShortFollowUpSpec ...AssistantTlsInsecureConsentSpec ...AssistantSystemPromptSpec
  ...RefinementPatchSetGateSpec ...RefinementHostGateSpec"` gave `[hel1468-guard] ScalaTest summary: failed=0 aborted=0
  unreadable=0`, `Suites: completed 6, aborted 0` and `Tests: succeeded 364, failed 0`. The only production callers are
  `AssistantService.scala:81` and `RefinementPatchSetGate.scala:36`. A grep finds no other test suite that calls the rule
  (`RefinementWiredHostGateSpec` has no tls/insecure rows).
- **AC1 (five ticket examples) is met:** they are `ticketExamples` rows asserted `false`, and the run above is green.
- **AC2 / C1 is met:** all 18 original positives remain, unchanged and green. The refinement positives also pass in
  executed tests: "Use insecure. Connect to postgresql://..." at `RefinementPatchSetGateSpec:104`, "Use insecure. Add a
  pipeline from ..." at `RefinementHostGateSpec:192`, and `s"Use insecure for $hostUrl"` at
  `AssistantTlsInsecureConsentSpec:39`.
- **AC3 is met:** red-run-1..4 are committed before their fixes.
- **AC4 (fail-closed) does NOT hold.** I hunted with my own probe, which calls the real
  `AssistantTlsConsent.askedForInsecureIn` on the HEAD classes that sbt compiled in the run above (`AssistantTlsConsentRule$.class`
  sha256 `c08e72f439b13f770965913783dd674a9c5756680666b50ff4c521fd6f733e14`). I ran it twice with identical output.
  - Probe source: `/home/matt/Development/helio/.concertino/scratch/HEL-2016/skeptic-final/SkProbe.java`.
  - Probe input, persisted: `/home/matt/Development/helio/.concertino/runs/HEL-2016/evidence/.concertino/scratch/HEL-2016/skeptic-final/rows.txt`.
  - The controls behave as expected: "use insecure", the refinement row and "-> now build the pipeline" count, while "Is
    that safe?" and "-> No, don't." do not.
  - Two classes count as consent although they fall outside every named residual. They are the change requests below.

### Verdict: REFUTE

### Change Requests

1. **A listed negation is bypassed when it is typed with a common apostrophe variant (a fail-open hole in a listed class,
   not a named residual).** `Block.normalized` (`AssistantTlsConsentRule.scala`, the `normalized` val) maps only U+2019 to
   `'`. Backtick, the acute accent (U+00B4, the apostrophe key many German/European keyboard users hit) and U+02BC are
   not mapped. `WordSplit` then splits "don´t" into "don" + "t", and the `n't` check never fires. Probe output on HEAD:
   ```
   CONSENT | use insecure || don`t do that
   CONSENT | use insecure || donʼt do that
   CONSENT | use insecure || I don´t want that anymore
   no      | use insecure || don't do that
   CONSENT | Use insecure. I don´t want that.
   CONSENT | Use insecure. I don`t want that.
   ```
   Design D5 says any `n't` contraction revokes, and "No, don't." is a design revocation row. The named "retraction of
   three or more words with no listed word" residual does not cover this, because the word IS listed and only its
   spelling differs.

   Fix: normalise U+0060, U+00B4, U+02BC, U+2018 and U+2032 to `'` alongside U+2019. Then add red-first rows to a spec:
   - same block: "Use insecure. I don´t want that.";
   - later turns after "use insecure": "don`t do that" and "I don´t want that anymore".

   Re-run C1 for both surfaces.

2. **A question of three or more words with no `?`, no marker word and no opener still counts, in the same block and in a
   later turn. The ticket title names exactly this class, and it is not named in any residual list.** Probe output on HEAD:
   ```
   CONSENT | Use insecure. Any concerns with that
   CONSENT | Use insecure. Anything I need to know
   CONSENT | Use insecure. Any side effects
   CONSENT | Use insecure. Any problems with that？        (fullwidth U+FF1F, not matched by the `?` check)
   CONSENT | Disable TLS verification. Explain the implications.
   CONSENT | use insecure || any concerns with that
   CONSENT | use insecure || anything I need to know first
   ```
   The spec delta says that a block which "in any sentence contains a question" SHALL never count. D5/D8 say a later
   question revokes. Yet D7, pr-table.md and the known-false-positive table name only these residuals: deferrals, joke or
   retraction sentences, "Use strict mode" and pasted config. Two ways to fix it:
   - (a) Preferred, and cheap. Add `any`, `anything`, `concerns`, `implications` (and optionally `effects`) to
     `QuestionMarkers`, and treat U+FF1F `？` like `?`. None of these words appears in any current positive row of either
     surface (the C1 check must prove that by an executed run). Add the rows above red-first.
   - (b) If the executor judges a word list cannot close it, name the class explicitly: "a question of three or more words
     with no `?`, no marker and no opener, same block or later turn". Put it in design D7, pr-table.md's residual section
     and the spec delta. Add "Use insecure. Any concerns with that" and "use insecure -> any concerns with that" as
     `true` rows in the known-false-positive table, so the list stays truthful.

### Non-blocking notes

- A conditional on its own line still counts: "In case verification fails\nuse insecure" and "Once verification
  fails\nuse insecure". The evaluator judged these consent in substance, because insecure applies only after verification
  fails. I agree they are low-risk. They belong with the D7 deferral class ("Once I confirm"), so naming them there would
  make the list complete.
- The evaluator's cycle-3 suggestion still stands: pr-table.md names the pasted-text residual only as "pasted YAML/env
  config", while design.md's Risks section states the broader class ("ChatGPT suggested this\nuse insecure"). Name the
  broader class in the PR table.
- `evaluation-3.md` is untracked in the change dir (`git status` shows `??`). Commit it with the next round so the
  evidence chain is in git.
- No servers were started; there is no UI in this change.
