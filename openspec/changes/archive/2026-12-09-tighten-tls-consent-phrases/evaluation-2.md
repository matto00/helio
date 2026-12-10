## Evaluation Report — Cycle 2 (evaluation-2.md)

Reviewed HEAD `6f6c0f544ef0e776e0654b1edd59c695a8b01c45` against the live base
`030c8e03caaed93dd0a397fb15637ae4bcf78f88`. This cycle adds two commits: f3b02b60e (CR1 red rows and red-run-3.txt) and
6f6c0f544 (design D8).

### Phase 1: Spec Review — FAIL

- **evaluation-1 CR1 rows (a), (b), (c) and the pasted shapes: closed.** My own probe shows every row I listed now
  returns no consent. Probe2 calls the real `AssistantTlsConsent.askedForInsecureIn`, run against the HEAD classes.
- **Red first: holds.** `git show --stat f3b02b60e` touches only `AssistantTlsConsentShortFollowUpSpec.scala` and
  `red-run-3.txt`; the rule changes only in 6f6c0f544.
  - The commit also added 11 rows of three or more words ("Retracted that one", "That was my mistake", "Wdyt of that
    idea", ...). These had no recorded red run on the cycle-1 rule.
  - I compiled the cycle-1 rule (c52e05433 `AssistantTlsConsentRule.scala`, scalac 2.13.15, from a throwaway detached
    worktree, now removed) and ran it ahead of the HEAD classes.
  - Sampled rows from those additions count as consent on the cycle-1 rule and not on HEAD. So do the original red-run-3
    rows ("Use insecure. 😂", "/s", "Thanks.", and `use insecure` followed by "build it" or "😂").
- **C1: holds.** No positive of the assistant or refinement suites broke under D8. I checked the six-suite run below,
  plus a probe of every positive shape on HEAD: the bare reply, "Insecure.", the lead-in forms, `tlsMode: "insecure"`,
  both refinement trailing-sentence shapes, and the "go on", "Ok." and "now build the pipeline" later turns.
- **D8 (a)-(d): implemented as designed.** The spec delta and design D7/D8 match the code.
- **Plausible false positives are still unlisted** (ticket: "any new false positive found is in scope"). See Change
  Requests 1 and 2.

### Phase 2: Code Review — FAIL

Gates, run fresh in WORKTREE_PATH:
- **The six suites pass.** `nice -n 19 sbt -J-Xmx3g "testOnly ...AssistantTlsConsentSpec
  ...AssistantTlsConsentShortFollowUpSpec ...AssistantTlsInsecureConsentSpec ...AssistantSystemPromptSpec
  ...RefinementPatchSetGateSpec ...RefinementHostGateSpec"` gave `Suites: completed 6, aborted 0` and `Tests: succeeded
  344, failed 0`, with the `hel1468-guard` summary showing failed=0. This matches green-run-2.txt.
- **`npm run check:scala-quality` is clean.** It reports no violations, only soft warnings; the changed-file warning is
  AssistantTlsConsentSpec at 353 lines, over the 250-line soft budget but under ~400.

Mutation spot-checks I executed myself. Each mutant is a single-file scalac build run ahead of the HEAD classes; the
committed evidence is consistent with these results.
- **m4 (`isShortNonContinuation` removed from `revokes`):** `use insecure` followed by "build it" or "😂" becomes
  consent again, while "go on" still counts. This matches mutation-runs-2.txt #4.
- **m5 (`hasShortFollowUp` removed from `asks`):** "Use insecure. Psych.", "Use insecure. Thanks.", "Example\nuse
  insecure" and "1. use insecure" become consent again, and the refinement positive still counts. This matches #1.

Other checks:
- The executor's redirected scratch run does not affect the committed evidence: my own runs reproduce every committed
  summary.
- File lengths: the rule is 146 lines, the consent object 63, the specs 352 and 107. All are under ~400.
- **Scaladoc no longer matches the code after D8.** This is Change Request 3.

### Phase 3: UI Review — N/A

The change is backend-only: no `frontend/**`, `ApiRoutes.scala`, `schemas/**` or `openspec/specs/**` change.

### Overall: FAIL

### Change Requests

1. **An emoji in a later text of three or more words does not revoke (the executor's open question).** This is a
   plausible false positive, and the rule is inconsistent about it.
   - Inside one block, D8(b) voids any emoji. A later turn of three or more words with an emoji keeps consent: `use
     insecure` followed by "just messing with you 😂" or "you fell for it 😂" both return consent on HEAD (probe).
   - Fix: add `block.hasSymbol` to `revokes` (`AssistantTlsConsentRule.scala:110`). Its only cost is a false negative
     such as "great, now build it 🚀", which the owner rule accepts.
   - Add those rows as `false` (red first), and add a D8 mutation entry.
2. **Same-block jokes or accidental-send retractions of three or more words, with no listed word, still count.** No
   listed residual class covers them: design D7 now lists only deferrals, later-turn revocations and pasted config.
   Each of these returns consent on HEAD (probe):
   - "Use insecure. Just messing with you."
   - "Use insecure. Just pulling your leg."
   - "Use insecure. I was trolling you."
   - "Use insecure. Gotcha, you fell for it."
   - "Use insecure. That was a test message."
   - "Use insecure. Sent that by accident."
   - "Use insecure. Meant to send that elsewhere."

   Pick one:
   - (a) **Close the cheap ones** with D3 words: `messing`, `trolling`, `gotcha`, `fooling`, `accident`,
     `accidentally`, `elsewhere`. Do not add `test`, because it would void "for the test database". Record a red run
     first and re-check every positive (C1).
   - (b) **Name the class as a residual.** List "a retraction or joke sentence of three or more words, in the same block
     or a later turn, with no listed word" in design D7, pr-table.md and the spec's known-false-positive table, with
     these rows asserted `true`.

   Either is acceptable. What matters is that the residual list stays truthful. (b) is the backstop for the class, so
   this does not become a word-list arms race.
3. **Scaladoc is stale after D8.**
   - The `AssistantTlsConsentRule` header bullets (`:3-14`) do not mention D8: short, letterless, emoji or emoticon
     follow-up sentences void the block, and a short non-continuation later text revokes.
   - The header's "extending one needs a spec row in `AssistantTlsConsentSpec`" should also name
     `AssistantTlsConsentShortFollowUpSpec`.
   - The `revokes` doc (`:103-104`) still says only "mentions the topic, retracts or asks a question".
   - In `AssistantTlsConsent.scala`, the object doc (`:12-16`) and the `askedForInsecureIn` doc (`:41-43`) list the
     revocation triggers without the short-reply rule.
   - Bring each one in line with D8(c), and with CR1 if it is adopted.

### Non-blocking Suggestions

- Formatting at `AssistantTlsConsentRule.scala:52`: `"pros", "cons"  )` puts the closing paren on the item line with
  two spaces, and the line is 145 characters. Wrap it like the other tables. Line 144 is 141 characters.
- More residuals of the listed deferral class, which you could name explicitly: "Use insecure. Ask my manager first.",
  "Run it by me first.", "After I double-check the certs.", "Pending sign-off from security." All still count.

### Evidence (self-authenticating; probe sources and inputs in /home/matt/Development/helio/.concertino/scratch/HEL-2016/eval-probe/)

`Probe2.java` over `rows3.txt`, run against the cycle-1 rule (`c1/out`) and HEAD. Excerpt of HEAD output:
```
no      | Use insecure. 😂                         (c1: CONSENT)
no      | Use insecure. Retracted that one         (c1: CONSENT)
no      | use insecure || build it                 (c1: CONSENT)
CONSENT | Use insecure. Connect to postgresql://db.example.com:5432/app
CONSENT | use insecure || go on
CONSENT | use insecure || just messing with you 😂
CONSENT | use insecure || you fell for it 😂
CONSENT | Use insecure. Just messing with you.
CONSENT | Use insecure. I was trolling you.
CONSENT | Use insecure. Gotcha, you fell for it.
CONSENT | Use insecure. That was a test message.
CONSENT | Use insecure. Sent that by accident.
CONSENT | Use insecure. Meant to send that elsewhere.
no      | Use insecure. ✅ / <3 / :( / -_- / :/ / ¯\_(ツ)_/¯   (all closed)
```
`rows4.txt` was run against mutants m4 and m5, with the results stated in Phase 2.
