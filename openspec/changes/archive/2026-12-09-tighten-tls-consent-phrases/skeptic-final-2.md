## Skeptic Report — final gate (round 2, skeptic-final-2.md)

Reviewed HEAD `bbc3ebfe6e06d69812ae279ed3096789ef36e76f` against the live base `7c81adeb023e0e78b4cc14ff62dfa4a178570282`
(from `resolve-review-base.sh main origin`).

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` gave `READY ambient=/home/matt/Development/helio branch=bug/assistant-tls-consent-tightening/HEL-2016`.
- **Diff scope:** the change touches four code files:
  - `AssistantTlsConsent.scala` (66 lines): the phrase rule moved out; `askedForInsecureIn` now uses `lastIndexWhere(asks)` with a check for later revocations.
  - `AssistantTlsConsentRule.scala` (162 lines, new).
  - `AssistantTlsConsentSpec.scala` (367 lines, was 143).
  - `AssistantTlsConsentShortFollowUpSpec.scala` (143 lines, new).

  Everything else is openspec artifacts. The only `-` lines in the test diff are the old two-line scaladoc, so no pre-existing row was removed. All four files are under ~400 lines.
- **Round-1 change requests are closed in code** (`git diff e9fbecbf8 bbc3ebfe6`):
  - CR1: `ApostropheLookalikes = "[`´ʼ‘’′]"`. `od -c` confirms the code points U+0060, U+00B4, U+02BC, U+2018, U+2019 and U+2032.
  - CR2: `isQuestion` now also checks `？` (hex `ef bc 9f`, U+FF1F), and `QuestionMarkers` gains `any`, `anything`, `concerns`, `implications` and `effects`.
- **Red first:**
  - `e9fbecbf8` (rows plus red-run-5.txt) comes before the fix `bbc3ebfe6`.
  - `git diff --stat cfc8fe41d e9fbecbf8 -- backend/src/main` is empty, so the red rows were run against the unchanged rule.
  - The earlier cycles' red→fix ordering (9648c1ea7→c52e05433, f3b02b60e→6f6c0f544, 42861bee2→d47f7a1e1) was already verified in round 1 and is unchanged.
  - One row, "Use insecure. Sounds good to you？", was added in the fix commit rather than the red commit. mutation-runs-4.txt #3 discloses this and records it red under a mutant that removes only the `？` check. That is acceptable, because the row's purpose is to isolate the `？` check, which the "any" marker would otherwise mask.
- **The suites on THIS head:** I ran `nice -n 19 sbt -J-Xmx3g "testOnly ...AssistantTlsConsentSpec ...AssistantTlsConsentShortFollowUpSpec ...AssistantTlsInsecureConsentSpec ...AssistantSystemPromptSpec ...patchsets.RefinementPatchSetGateSpec ...patchsets.RefinementHostGateSpec ...AssistantProposalToolSchemasSpec -- -oC"`. Results:
  - `[hel1468-guard] ScalaTest summary: failed=0 aborted=0 unreadable=0`
  - `Suites: completed 7, aborted 0`
  - `Tests: succeeded 410, failed 0`

  That is the six consent suites (390, matching green-run-4.txt) plus the tool-schema golden suite, which is the only other test file under the assistant/refinement paths that mentions `insecure`.
- **Other callers:** a grep finds only two production callers, `AssistantService.scala:81` and `RefinementPatchSetGate.scala:36`. No other test suite calls `AssistantTlsConsent` or `askedForInsecure`.
- **The compiled classes are HEAD's:** the compiled `AssistantTlsConsentRule$.class` (sha256 `0df96837…2575`) contains the string `implications`.
- **`npm run check:scala-quality`:** `clean`, EXIT=0. There is one soft-budget warning, on `AssistantTlsConsentSpec.scala` (wc 367, over the 250 soft budget but under the binding ~400 limit).
- **AC1 (the five ticket examples):** they are the `ticketExamples` rows, asserted `false`, and the run is green.
- **AC2 / C1:**
  - All 18 original positives are present unchanged and green.
  - The refinement positives are green in executed suites: `RefinementPatchSetGateSpec:104` ("Use insecure. Connect to postgresql://…"), `RefinementHostGateSpec:192` ("Use insecure. Add a pipeline from …") and `AssistantTlsInsecureConsentSpec:39` (`Use insecure for $hostUrl`).
  - My own probe (below) reproduces CONSENT on every positive shape and on the continuation rows.
- **AC3:** red-run-1 through red-run-5 are committed before their fixes.
- **AC4 (fail-closed):**
  - `askedForInsecureIn` can only remove consent relative to the base `texts.exists(asks)`.
  - `asks` is the old instruction test with more void conditions and a stricter tail.
  - I hunted new near-misses with the real `askedForInsecureIn` on HEAD's compiled classes, using the round-1 probe `/home/matt/Development/helio/.concertino/scratch/HEL-2016/skeptic-final/SkProbe.java` with input `/home/matt/Development/helio/.concertino/scratch/HEL-2016/skeptic-final-2/rows.txt`. Rows still counted as consent:
    ```
    CONSENT | Use insecure. You sure about that                 (named: 3+ word question, no ?/marker/opener)
    CONSENT | Use insecure. Explain the consequences first      (same named class)
    CONSENT | Use insecure. Doing so is fine right              (same named class)
    CONSENT | use insecure || you sure about that               (same named class, later turn)
    CONSENT | Use insecure. Sounds good to you؟                 (Arabic ?; literally "no `?`", the same class)
    CONSENT | Use insecure. I don＇t want that.                  (U+FF07 fullwidth apostrophe)
    CONSENT | use insecure || don＇t do that                     (U+FF07)
    CONSENT | Use insecure. I donˈt want that.                  (U+02C8)
    ```
    Everything else in the probe was voided: negations in caps, "Do not.", "Or don´t.", the quoted, blockquoted and bulleted "use insecure", and "cancel that" followed by "ok".
  - Re-consent after a revocation ("use insecure || cancel that || use insecure") counts. That is correct: the latest request wins.
  - The only rows outside the named residual classes are the U+FF07 and U+02C8 apostrophe variants. Typing one of them inside an otherwise ASCII "don't" is implausible: a full-width IME also makes the letters full-width. I record them as a non-blocking note, not a REFUTE.
- **Residual lists are truthful:**
  - Design D7 and D8(f), pr-table.md:121-136, the spec delta's "Known residuals" paragraph and the known-false-positive table in `AssistantTlsConsentSpec` all name the same classes: deferrals; joke or retraction sentences of 3+ words; questions of 3+ words with no `?`, marker or opener; conditional or pasted lead-ins with no colon or comma; "Use strict mode"; pasted config.
  - Each named class has rows asserted `true`, and the suites run green on them.
- **No UI change:** no `frontend/**` is touched, so no servers were started.

### Verdict: CONFIRM

### Non-blocking notes
- The apostrophe normalisation is a closed list. U+FF07 (fullwidth apostrophe) and U+02C8 still split "don't" (probe rows above). This is low plausibility. A future tightening could map them too, or treat any `n` + non-letter + `t` as a contraction.
- Chinese-punctuation IMEs emit `：` and `，`. With those, "Steps：\nuse insecure" is not caught by the colon/comma line-end check. This falls in the named pasted-lead-in class.
- `toLowerCase` uses the JVM default locale. Under a Turkish locale, an upper-case `I` in a listed word would not match. This predates HEL-2016 and does not matter for an English/C locale deployment.
- `AssistantTlsConsentSpec.scala` is 367 lines, under the ~400 limit. Another round of rows should go to the follow-up spec instead.
