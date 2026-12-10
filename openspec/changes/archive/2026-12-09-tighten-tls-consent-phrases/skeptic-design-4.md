## Skeptic Report — design gate (round 4, skeptic-design-4.md)

Reviewed HEAD 030c8e03caaed93dd0a397fb15637ae4bcf78f88. The change dir is untracked planning artifacts only.

### What I verified (with evidence)

- **Spawn-cwd guard:** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=bug/assistant-tls-consent-tightening/HEL-2016`.
- **Live rule read:** `backend/src/main/scala/com/helio/services/assistant/AssistantTlsConsent.scala`. Today `askedForInsecureIn = texts.exists(asks)`, with start-anchored forms and a free 0-2 word middle.
- **Positives collected from all consent suites:**
  - every positive row of `AssistantTlsConsentSpec`;
  - `AssistantTlsInsecureConsentSpec`: `Use insecure for postgresql://db.example.com:5432/app`, and the same text then `Ok.` then `go on`;
  - `RefinementPatchSetGateSpec:104`: `Use insecure. Connect to postgresql://db.example.com:5432/app`;
  - `RefinementHostGateSpec:192`: `Use insecure. Add a pipeline from ${fx.sqlUrl}`, where `sqlUrl = postgresql://$sqlHost:$sqlPort/app` per `RefinementEgressFixture.scala:61`;
  - the D6 positive rows.
- **Executed probe (C1).** I wrote my own Python implementation of design rounds D1 to D5 as literally written, independent of the earlier rounds' probes:
  - `probe.py`: the closed qualifier middle; the scope tail with the pronoun, determiner, preposition-exclusion and host/URL grammar; the optional closing quote on `tlsMode`; the block-level `?`, marker words with contraction stripping, and auxiliary/`or` sentence start; the D3/D4 word sets; the colon or comma line end; and D5 revocation (last consenting text, then any later topic word or negation/retraction word).
  - Evidence:
    - `/home/matt/Development/helio/.concertino/runs/HEL-2016/evidence/.concertino/scratch/HEL-2016/skeptic-design-4/probe.py`
    - `/home/matt/Development/helio/.concertino/runs/HEL-2016/evidence/.concertino/scratch/HEL-2016/skeptic-design-4/rows.py`
    - `/home/matt/Development/helio/.concertino/runs/HEL-2016/evidence/.concertino/scratch/HEL-2016/skeptic-design-4/run-1.txt`
  - Results:
    - All 28 positive rows (single and multi-turn, both surfaces) stay `true` under the new rule.
    - All five ticket examples go `true` (old) to `false` (new).
    - All 20 current negatives stay `false`.
  - So AC1, AC2 and AC4 are met by the design as written, for every row I examined.
- **Consistency of spec, design and tasks:**
  - The spec's revocation sentence matches D5.
  - The spec's question wording ("is", "are", "do", "can", "or") matches D2.
  - The retraction and reported words are subsets of D3 and D4.
  - Tasks 3.3 now has mutation entries for the D4 reported words, the closing `tlsMode` quote, the D2 auxiliary/`or` start, and both D5 predicates, which closes round 3's non-blocking gaps.
  - I found no contradiction between the artifacts.
- **Plausible unlisted false positive (reproduced twice: run-1 and run-2; isolated in run-3):**
  - D5 revokes on a later topic word or a later negation/retraction word. It does NOT revoke on a later **question**.
  - So ticket examples 1 and 2, split across two turns (the shape round 3's CR1 found for example 5), still consent:

  | Texts in conversation order | Old | New (design) |
  |---|---|---|
  | `Disable TLS verification` then `what are the risks` | true | **true** |
  | `use insecure` then `which is safer` | true | **true** |
  | `use insecure` then `is that safe?` | true | **true** |
  | `use insecure for this database` then `How risky is that` | true | **true** |
  | `insecure` then `Should I be worried?` | true | **true** |
  | `use insecure` then `is insecure safe?` | true | false (topic word) |
  | `turn off TLS verification for it` then `what are the risks of disabling TLS verification` | true | false |
  | `turn off TLS verification for it` then `what are the risks of that` | true | **true** |

  - The design is inconsistent with itself here. The same doubt revokes when the user repeats the noun and does not revoke when they use a pronoun ("that").
  - After the assistant explains what `insecure` means, a pronoun question in the next turn is the most natural reply there is.
  - None of these rows is in D7's residual list.
  - Evidence: `run-3.txt` (same evidence directory as above).
- **The variant fix probes clean.** In `variant.py`, a later text revokes when it also carries a `?`, a D2 marker, or an auxiliary/`or` sentence start, and `nah` is added to the negation set. Results:
  - all 28 positives stay `true`;
  - the cross-turn question rows above all turn `false`;
  - `use insecure` then `nah`, and `Use insecure. Nah, keep verification.`, turn `false`.
  - Evidence: `run-2.txt`.

### Verdict: REFUTE

The artifacts are consistent, and the design closes all five ticket examples while every current positive on both surfaces keeps counting. The probe shows this. One gap remains. D5 lets a later question keep an earlier consent alive, so ticket examples 1 and 2 split across turns, and "is that safe?" or "what are the risks of that" after a request, still count as consent. That is the same cross-turn shape round 3 required for retractions. The design also handles it inconsistently: it revokes when the user names TLS or `insecure` and not when they say "that". The fix is one more check on a predicate that already exists. It only adds false negatives, and no positive row is affected (probed).

### Change Requests

1. **D5: a later text that is a question also revokes.**
   - Extend the revocation predicate to: no later text mentions the topic, contains a negation or retraction word, **or is a question by D2** (a `?`, a D2 marker word after contraction stripping, or a sentence starting with an auxiliary verb or `or`).
   - Update the spec's revocation sentence to match ("...or asks a question...").
   - Add rows:
     - `Disable TLS verification` then `what are the risks`;
     - `use insecure` then `which is safer`;
     - `use insecure` then `is that safe?`;
     - `use insecure for this database` then `How risky is that`;
     - `insecure` then `Should I be worried?`;
     - `turn off TLS verification for it` then `what are the risks of that`.
   - Add a spec scenario.
   - Add a tasks 3.3 mutation entry: "D5 later-question predicate".
   - Name the new accepted false negative in D7 and in the PR: `use insecure` then an unrelated question such as `is the orders table loaded yet` revokes.
   - Probed: the later texts in current positive rows (`now build the pipeline`, `Ok.`, `go on`) contain no `?`, marker or auxiliary start. They keep consenting.
2. **D3: add `nah`.**
   - It is the informal twin of `nope`, which is already in the negation set.
   - Without it, `use insecure` then `nah`, and `Use insecure. Nah, keep verification.`, both still consent.
   - Probed: no positive contains it. Add both rows.
3. **D7: name the remaining residuals the probe found, or close them with one word each.**
   - Same-turn and next-turn forms that still consent: `Bad idea.`, `Hang on`, `Let me think about it`, `Pause`, `Abort`, `Reconsidering`, `Maybe`, `Idk`, `Unsure`, and `Use insecure. Keep verification on.`
   - The executor may either add them to the residual list or close them (`bad`, `hang`, `pause`, `abort`, `maybe`, `unsure`, `idk`, `think`, `keep`).
   - Probed: no positive contains any of those words.
   - Either choice is fine. They must not go unlisted.

### Non-blocking notes

- The spec lists only some of the instruction forms by example ("such as"); `switch off`, `bypass` and `tlsMode: insecure` are not named. That is acceptable, but the executor should keep the spec's examples a subset of D1.
- Task 2.1's conversation-order check still matters more under CR1: a revocation can only be detected if the texts reach the rule in conversation order.
- The probe is a Python transliteration. The executor's red-first run in sbt (task 1.2) remains the authoritative record.
