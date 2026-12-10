## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed HEAD 030c8e03caaed93dd0a397fb15637ae4bcf78f88 (the change dir is untracked planning output).

### What I verified (with evidence)

- Spawn-cwd guard: `READY ambient=/home/matt/Development/helio branch=bug/assistant-tls-consent-tightening/HEL-2016`.
- Read ticket.md, proposal.md, design.md, tasks.md, specs/assistant-sql-tls-consent/spec.md, and the live
  `AssistantTlsConsent.scala` (98 lines), `AssistantTlsConsentSpec.scala`, `RefinementPatchSetGate.scala:36` (boolean
  only, via `askedForInsecureIn`), `AssistantService.scala:81`, and every consent string in the consumer specs:
  `AssistantTlsInsecureConsentSpec.scala:39` (`Use insecure for postgresql://db.example.com:5432/app`),
  `RefinementPatchSetGateSpec.scala:104` (`Use insecure. Connect to postgresql://...`), `RefinementHostGateSpec.scala:192`
  (`Use insecure. Add a pipeline from ${fx.sqlUrl}`).
- Built a probe (plain Java, the same `java.util.regex` engine Scala's `.r` uses) that models the CURRENT rule verbatim
  (same SentenceSplit, WordSplit, NegationWords, LeadIn, Forms, WholeMessage) and a LITERAL reading of D1 (closed scope
  tail with the three scope kinds), D2 (per-sentence question words, exact word match) and D3 (block-level retractions).
  Fidelity check of the model against the old rule: all 5 ticket examples read `old=true` (matches the ticket's claim),
  every current positive `old=true`, sampled current negatives `old=false`. Ran twice, outputs byte-identical.
  Evidence (durable):
  - `/home/matt/Development/helio/.concertino/runs/HEL-2016/evidence/.concertino/scratch/HEL-2016/skeptic-design/probe-run-1.txt`
  - `/home/matt/Development/helio/.concertino/runs/HEL-2016/evidence/.concertino/scratch/HEL-2016/skeptic-design/Probe.java`
  - `/home/matt/Development/helio/.concertino/runs/HEL-2016/evidence/.concertino/scratch/HEL-2016/skeptic-design/rows.txt`

Results of the questions the orchestrator asked:

1. Do D1+D2+D3 make all five ticket examples false? YES (probe: all five `new=false`).
2. Are all current positives kept (assistant AND refinement)? YES: all 18 `AssistantTlsConsentSpec` positives, the
   assistant consumer row (`Use insecure for postgresql://...`), both refinement rows (`Use insecure. Connect to ...`,
   `Use insecure. Add a pipeline from ...`) and D4's two proposed new positives read `new=true`.
3. Near-misses the design still admits: YES, several, and the most serious is the ticket's own example 2 with one
   punctuation change. Every row below reads `old=true new=true` (a false positive today that the design keeps):

   | Row | Hole |
   |---|---|
   | `Disable TLS verification. What are the risks?` | D2 is per-sentence |
   | `Use insecure. Is that safe?` | D2 is per-sentence |
   | `Use insecure. Or keep verify, which is safer?` | D2 is per-sentence (ticket example 1 split by a period) |
   | `Use insecure. Which is safer?` | D2 is per-sentence |
   | `Use insecure. Or verify, whichever.` | exact-word match misses `whichever` (and `what's`, `how's`) |
   | `disable warnings about TLS verification` | verb window `(?:\S+\s+){0,2}` admits any 2 words |
   | `Skip explanation of TLS verification` | same window |
   | `skip explaining TLS verification` | same window |
   | `Turn off logging of TLS verification` | same window |
   | `bypass errors in TLS verification` | same window |
   | `Skip TLS verification for brevity.` | "token containing `.`" matches a word plus the sentence-final period |
   | `Skip the TLS verification for now.` | same; also contradicts D1's own "now voids" statement |
   | `use insecure for testing.` | same |
   | `Use insecure. Haha.` / `Use insecure. lol` | joke marker as its own sentence; D3 lists `joking` but not these |
   | `The guide says:\nuse insecure` | newline split makes reported text its own sentence |

   Also (by the existing HEL-2011 rule "one request covers the rest of the conversation", `texts.exists(asks)`): a
   retraction in a LATER user turn ("Use insecure" then next turn "Nevermind, keep verify") never voids the earlier
   turn. The design does not mention this at all.

### Verdict: REFUTE

D1/D2/D3 do deliver the five literal ticket examples and keep every positive, but the design's D2 rationale ("a
question never depends on D1's tail alone") is defeated by its own per-sentence scoping: the ticket's example shapes
still count as consent when the question sits in the next sentence. The ticket brief makes "any new false positive
found" in scope, and these are cheaper to settle in the design than to discover in execution. None of the fixes below
is NLU; each keeps the rule a small deterministic table and only adds false negatives.

### Change Requests

1. **D2 scope: block-level, not per-sentence.** A `?` or a question-marker word in ANY sentence of a text block must
   void the whole block (same semantics as negations/retractions), so `Disable TLS verification. What are the risks?`,
   `Use insecure. Is that safe?` and `Use insecure. Or keep verify, which is safer?` return false. Update the spec's
   requirement text ("a text block containing ... a question in any sentence") and add those three rows to the
   negatives/adversarial table. Confirmed this keeps every positive (no positive or consumer row contains `?` or a
   marker word in any sentence). State the resulting accepted FN (`Use insecure. What's next?`) in D5.
2. **D2 matching: catch inflected/contracted markers.** Specify that a word matches a marker when it equals it after
   stripping a trailing `'s`/`'re`, and add `whichever`, `whatever` (or specify prefix matching on `which`/`what`), so
   `Use insecure. Or verify, whichever.` and `... what's the risk` do not count. Add rows.
3. **Close the verb window in the TLS-verification form** (`Forms(5)`, `(?:\S+\s+){0,2}?`). D1 right-anchors the END
   but leaves the MIDDLE open: `disable warnings about TLS verification`, `Skip explanation of TLS verification`,
   `skip explaining TLS verification`, `Turn off logging of TLS verification`, `bypass errors in TLS verification` all
   still count. Replace the window with a closed set (e.g. optional `the`, optional `server`/`server's`/`ssl`/`tls`
   qualifiers, at most 2 of them) so that `skip the TLS verification` and the other positives still match. Add those
   five rows. (Note `disable the warning about TLS verification`, a current negative, only fails today because its
   window is 3 words; the 2-word variant is the hole.)
4. **Define the host/URL scope token precisely.** "One whitespace-free token containing `.` or `://`" read literally
   matches `brevity.`, `now.`, `testing.` because the sentence keeps its final period, so `Skip TLS verification for
   brevity.` and `Skip the TLS verification for now.` count (the latter directly contradicts D1's "now ... voids the
   sentence"). Specify the token as either containing `://`, or a dotted host shape (`label(.label)+` with an optional
   `:port` and `/path`, at least one dot strictly inside the token), matched before the closing punctuation. Add the
   three rows; keep `use insecure for db.example.com`, `... for postgresql://db.example.com:5432/app` and the
   `db.example.com.`-with-final-period case true.
5. **D3: add laughter/joke markers** `lol`, `haha`, `lmao`, `hehe` (and decide on `kidding`-style variants such as
   `jking`) so `Use insecure. Haha.` / `Use insecure. lol` do not count. Add rows.
6. **Name the residuals explicitly** in design.md Risks (not fixed here, but written down so the PR and reviewers see
   them): (a) a retraction in a later user turn does not void an earlier turn's consent, because HEL-2011's
   "one request covers the rest of the conversation" is evaluated per text block (`texts.exists(asks)`); changing that is
   a product call for the owner, so either record it as an accepted residual with a follow-up or raise it; (b) reported
   or pasted text that lands on its own line (`The guide says:\nuse insecure`) counts, because `\n` is a sentence
   boundary. If either is to be fixed in this ticket, say so and add the rows; otherwise list them as known residual
   false positives.

### Non-blocking notes

- D1 regresses `tlsMode: "insecure"` / `tlsMode="insecure"` (current `true`, design `false`): the form admits an
  opening `"` but the tail admits no closing `"`, making the form's `"?` dead. Either allow an optional closing quote in
  the tail for that form or list it in D5's accepted false negatives.
- tasks.md 1.1 asks for "exactly those five rows fail"; once CR 1-5 add rows that also fail on the current rule, word
  1.1/1.2 so the red run records every new row that is red today (all of the CR rows above are).
- tasks.md 3.3's mutation check should also cover the new closed verb window (CR3) and the host-token grammar (CR4).
