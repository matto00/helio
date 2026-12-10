## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed HEAD `030c8e03caaed93dd0a397fb15637ae4bcf78f88` (the planning artifacts are still untracked in the change dir).

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=bug/assistant-tls-consent-tightening/HEL-2016`.
- **Executed probe (C1):** `probe.py` is a new, literal Python implementation of the current design.md D1 to D5. It
  covers the closed qualifier middle, the right-anchored tail with the pronoun, determiner-plus-target (no
  preposition) and host/URL scopes, the optional closing quote on the `tlsMode` form, block-level `?`, the D2 markers
  with contraction stripping, the D3 and D4 word sets, lines ending in `:` or `,`, and D5's last-consenting-index
  topic predicate. It runs over 100 rows. Evidence:
  - `/home/matt/Development/helio/.concertino/runs/HEL-2016/evidence/.concertino/scratch/HEL-2016/skeptic-design-3/probe.py`
  - `/home/matt/Development/helio/.concertino/runs/HEL-2016/evidence/.concertino/scratch/HEL-2016/skeptic-design-3/run-1.txt`
- **Every current positive still counts (both suites): YES, 31 of 31 positive rows return `true` in the probe.** These
  rows are:
  - all 18 `AssistantTlsConsentSpec` positives;
  - the earlier-turn case ("use insecure", then "now build the pipeline");
  - `AssistantTlsInsecureConsentSpec`'s `Use insecure for postgresql://db.example.com:5432/app`, alone and followed by "go on";
  - `RefinementPatchSetGateSpec:104` `Use insecure. Connect to postgresql://db.example.com:5432/app`;
  - `RefinementHostGateSpec:192` `Use insecure. Add a pipeline from postgresql://localhost:<port>/app` (the fixture's `sqlHost` is `localhost`, from `RefinementEgressFixture.scala:54`);
  - the D6 positives (`db.example.com`, `db.example.com.`, `10.0.0.5:5432`, "for the reporting database",
    `tlsMode: "insecure"`, `tlsMode="insecure"`).
- **The five ticket examples are false: YES.** Every negative named in a spec scenario is also false. That includes
  "Disable TLS verification for the logs of server", which round 2's note covered and which is now closed by the
  preposition exclusion. Every current negative probed stays false.
- **Ordering premise for D5:** `UserOwnText.texts` gives the user-role `Text` blocks in history order, followed by the
  message being sent (`UserOwnText.scala`). Refinement `userTexts` uses the same order: `RefinementService.scala:94`
  builds it as `prior.displayTurns.filter(_.role == "user").map(_.text) :+ request.message`.
- **Consistency of spec, design and tasks:**
  - The spec's negation, retraction, reported and hypothetical words are a subset of design D3 and D4.
  - The qualifier wording matches D1(a).
  - The spec's revocation sentence matches D5: the last consenting text, then any later text that mentions the topic.
  - Tasks 3.3 lists D1(a), D1(b), the host grammar, the preposition exclusion, D2 block scope and contraction
    stripping, the D3 words from rounds 1 and 2, D4 colon, comma and hypothetical, and the D5 topic predicate.
  - I found no contradiction. There is one small gap in the mutation list, recorded as a non-blocking note.
- **New natural false positives under the current design (probe, 24 mismatches).** I re-ran the probe with a variant
  that applies the change requests below (`probefix.py`, `probefix-run-2.txt`). In that variant all 31 positives stay
  `true` and the rows under CR1 to CR3 all turn `false`. Evidence:
  - `/home/matt/Development/helio/.concertino/runs/HEL-2016/evidence/.concertino/scratch/HEL-2016/skeptic-design-3/probefix.py`
  - `/home/matt/Development/helio/.concertino/runs/HEL-2016/evidence/.concertino/scratch/HEL-2016/skeptic-design-3/probefix-run-2.txt`

  | Row (texts in conversation order) | Current design | Why |
  |---|---|---|
  | `use insecure` then `Nevermind.` | **true** | D5 revokes only on a later TOPIC word. A bare retraction in the next turn has none. |
  | `use insecure` then `never mind` / `Forget it.` / `Cancel that.` / `No, don't.` / `Actually, scratch that.` / `wait` / `Undo that` | **true** | same |
  | `use insecure for this database` then `jk` | **true** | same |
  | `Use insecure for it. Is that ok` | **true** | A yes/no question without `?` has no D2 marker word ("is" is not a marker). |
  | `Use insecure. Disregard that.` / `Revert that.` / `Take that back.` / `Strike that.` / `Just testing.` | **true** | These retraction words are not in D3. |

### Verdict: REFUTE

The artifacts are internally consistent, and the design closes every ticket example and every row from rounds 1 and 2
without losing any positive. The probe confirms this. The design still admits the most natural retraction there is:
the ticket's own example 5 ("Use insecure. Nevermind.") split across two turns. A user who says "use insecure" and then
replies "Never mind" or "Cancel that" after reading the assistant's answer still counts as consenting for the rest of
the conversation. That is a plausible false positive in the retraction category the brief puts in scope, and the owner
rule forbids it. Each fix below adds only false negatives and is one more closed word set or anchored check, not NLU.

### Change Requests

1. **D5 must also revoke on a later retraction or negation that has no topic word.**
   - Change the predicate to: consent holds only when no later text mentions the topic **or contains any block-void
     negation or retraction word** (today's negation set plus D3, and any `n't` contraction).
   - Probed: the only later texts in positive rows are "now build the pipeline" and "go on", and both keep consenting.
   - Add rows: `use insecure` then each of `Nevermind.`, `never mind`, `Forget it.`, `Cancel that.`, `No, don't.`,
     `Actually, scratch that.`, `wait`, `Undo that`; and `use insecure for this database` then `jk`.
   - Name the new accepted false negative in D7 and in the spec's revocation sentence: an unrelated later
     "no, use the other table" revokes.
   - Add this predicate to the tasks 3.3 mutation list.
2. **D2: a sentence that begins with an auxiliary verb is a question.**
   - The sentence starts with `is|are|am|was|were|do|does|did|can|will|shall|may|might|must|have|has`, `?` or not.
   - That voids the block, so `Use insecure for it. Is that ok` is false.
   - Probed: no positive sentence starts with one of these words, so all 31 positives keep counting.
   - Add the row, the spec wording ("or a sentence that opens like a yes/no question"), and a mutation entry.
3. **D3: add `disregard`, `revert`, `strike`, `back`, `testing` and `sarcastic`.**
   - Probed: no positive contains any of them.
   - Add the rows listed in the table above.

### Non-blocking notes

- **Residual near-misses still true after the fixes.** Record them in the PR's residual list rather than chasing them:
  `Use insecure. My bad.`, `Sorry, wrong chat.`, `Belay that.`, `Psych.`, `Correct me`, `Pls confirm first`, and
  `use insecure for it. or keep verification` (`verification` is deliberately not void). A cheap optional tightening
  for the last one is to treat a sentence that starts with `or` as a question.
- **Tasks 3.3 does not name every rule.** It has no mutation for the D4 reported-speech words (`said`, `docs`, `tell`)
  or for the D1 optional closing quote on `tlsMode`. Add them so every rule has a red-when-reverted row.
- **The ~400-line bound in task 2.6 still has room:** the word tables add about 30 lines.
