## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed HEAD 030c8e03caaed93dd0a397fb15637ae4bcf78f88 (the change dir is untracked planning output).

### What I verified (with evidence)

- Spawn-cwd guard: `READY ambient=/home/matt/Development/helio branch=bug/assistant-tls-consent-tightening/HEL-2016`.
- Read ticket.md, proposal.md, design.md, tasks.md, specs/assistant-sql-tls-consent/spec.md, and the live
  `AssistantTlsConsent.scala` (98 lines), `UserOwnText.scala`, `AssistantTlsConsentSpec.scala` (18 positives),
  `RefinementPatchSetGate.scala:36`, `RefinementService.scala:70,94`, `RefinementConversationTurns.scala:56,84`, and every
  consent string in `AssistantTlsInsecureConsentSpec` (`Use insecure for postgresql://...`, plus the earlier-turn case
  `asked` then `"go on"` at :201-207), `RefinementPatchSetGateSpec:104` and `RefinementHostGateSpec:192`
  (`fx.sqlUrl` = `postgresql://localhost:<port>/app`, `RefinementEgressFixture.scala:54,61`).
- **D5 text ordering (verified in code, not assumed):** `UserOwnText.texts` = user-role `Text` blocks in history order
  `:+ message`; refinement `userTexts` = `prior.displayTurns.filter(user).map(_.text) :+ request.message`, where
  `displayTurns` is only ever appended (`prior.displayTurns ++ Vector(user, assistant)`) and the stored user text is the
  raw `request.message` (not the context-wrapped `RefinementPrompt.userMessage`). Both are conversation order, last = the
  message being sent. D5's ordering premise holds for both callers.
- **Executed probe** (Java, the same `java.util.regex` engine): OLD = the current rule verbatim; NEW = a literal reading
  of design round 2 (D1 closed middle + sentence-final tail with the three scope kinds and the host grammar, D2
  block-level markers with contraction stripping, D3, D4 incl. line-ending `:`, D5 as written with `verify` as a word).
  Fidelity: every current positive reads `old=true`, sampled current negatives `old=false`, all 5 ticket examples
  `old=true`. Ran twice, byte-identical. Durable evidence:
  - `/home/matt/Development/helio/.concertino/runs/HEL-2016/evidence/.concertino/scratch/HEL-2016/skeptic-design-2/Probe.java`
  - `/home/matt/Development/helio/.concertino/runs/HEL-2016/evidence/.concertino/scratch/HEL-2016/skeptic-design-2/rows.txt`
  - `/home/matt/Development/helio/.concertino/runs/HEL-2016/evidence/.concertino/scratch/HEL-2016/skeptic-design-2/probe-run-1.txt`

Answers to the orchestrator's questions:

1. **All five ticket examples false?** YES (`old=true new=false` each).
2. **Every current positive kept, both suites?** YES: all 18 `AssistantTlsConsentSpec` positives, the earlier-turn row,
   `AssistantTlsInsecureConsentSpec`'s `Use insecure for postgresql://...` and its `asked || "go on"` history case, both
   refinement rows (`Use insecure. Connect to ...`, `Use insecure. Add a pipeline from postgresql://localhost:54321/app`),
   and the design's new positives (`db.example.com`, `db.example.com.`, `10.0.0.5:5432`, `the reporting database`,
   `tlsMode: "insecure"`, `tlsMode="insecure"`) all read `new=true`.
3. **Every round-1 table row closed?** YES, all 17 (including the later-turn "Nevermind, keep TLS verification on" and
   `The guide says:\nuse insecure`). The D7 accepted false negatives all read `new=false` as the design states.
4. **Near-misses the design still admits (false positives, `old=true new=true`):**

   | Row | Hole |
   |---|---|
   | `Use insecure. On second thought, keep verify.` | a retraction toward verify inside the SAME block: `verify` is a revocation signal only across turns (D5), not within a block |
   | `Use insecure. Changed my mind, use verify.` | same; "changed my mind" is not a listed retraction |
   | `Use insecure. Hmm, keep verify.` | same |
   | `Use insecure. Then again, verify is better.` | same |
   | `Use insecure. Hold on.` / `Use insecure. Second thoughts.` | retraction words not listed |
   | `Use insecure` then `Turn TLS verification back on` | D5 only revokes on negation/question/retraction/reported/`verify`; a positively phrased re-enable is none of those |
   | `Use insecure` then `Enable TLS verification` | same |
   | `Use insecure` then `re-enable certificate verification` | same |
   | `Use insecure` then `Go back to verified TLS` / `Keep SSL verification on` | same |
   | `Hypothetically,\nuse insecure` | `\n` is a sentence boundary, so a lead clause on its own line (no colon) does not reach the anchored form; `Hypothetically, use insecure` on one line is correctly false |
   | `If verification fails\nuse insecure` / `If the cert is self-signed.\nUse insecure.` | same; a conditional in the previous line/sentence |

   Lower-severity, listed only as notes: `Disable TLS verification for the logs of server` (scope tail's 2 free words
   admit a preposition), `use insecure for script.py` (host grammar; arguably still a request), `Example\nuse insecure`
   and `Copied from the wiki\n\nuse insecure` (the design's own named residual: pasted text with no colon or reported word).

5. **Is D5 sound and correctly scoped?** Its premise (ordering) is sound and it only ever removes consent, so it is
   inside the owner rule. But its predicate does not achieve its stated goal: "a later user message ... asks for
   verify" is implemented as the literal word `verify`, so every natural way to ask for verification back without that
   word keeps the earlier consent (table above). It is also inconsistent with the single-block rule, where `verify`
   revokes nothing.

**Fix check (C1, executed):** a variant probe (`ProbeFix.java`) applying exactly the change requests below keeps all 28
positive rows (both suites + design positives + the `go on` history case) `true` and turns every row in the table above
`false`. A first variant that also added `example` as a reported word broke `db.example.com` and both
`postgresql://db.example.com` consumer rows, which is why CR 3 names `example` as a word NOT to add. Evidence:
- `/home/matt/Development/helio/.concertino/runs/HEL-2016/evidence/.concertino/scratch/HEL-2016/skeptic-design-2/ProbeFix.java`
- `/home/matt/Development/helio/.concertino/runs/HEL-2016/evidence/.concertino/scratch/HEL-2016/skeptic-design-2/probefix-run-1.txt`
- `/home/matt/Development/helio/.concertino/runs/HEL-2016/evidence/.concertino/scratch/HEL-2016/skeptic-design-2/rows-extra.txt`

### Verdict: REFUTE

The design closes the ticket's examples and every round-1 hole without losing a positive, but it still admits natural
false positives in two of the categories the ticket brief puts in scope (retractions, hypotheticals), and D5 does not
deliver what it claims ("revokes ... or asks for verify"). Each fix below is one more closed word set or a simpler
predicate, not NLU, and only adds false negatives.

### Change Requests

1. **D5: revoke on any later non-consenting text that mentions the topic.** Replace "mentions the topic AND is voided
   or contains `verify`" with "mentions the topic" (and add `secure` to the topic words). This is simpler, strictly more
   fail-closed, and closes `Turn TLS verification back on`, `Enable TLS verification`, `re-enable certificate
   verification`, `Go back to verified TLS`, `Keep SSL verification on`, `Changed my mind, keep it secure`. Probed: no
   positive or consumer row has a later topic-mentioning turn (`now build the pipeline`, `go on` keep consenting). Name
   the new accepted false negative (a later on-topic remark such as "the TLS error is gone now" revokes) in D7 and the
   spec, and update the spec sentence "...does not consent and either asks for `verify` or contains a question..." to
   match. Add those six rows.
2. **D3: make the block-level void set consistent with D5's revocation signal.** Add `verify`, `verified`, `secure`,
   `enable`, `enabled`, `mind`, `second`, `thought`, `thoughts`, `hold`, `hmm`, so `Use insecure. On second thought,
   keep verify.`, `Changed my mind, use verify.`, `Hmm, keep verify.`, `Then again, verify is better.`, `Hold on.`,
   `Second thoughts.` return false. (Probed: no positive contains any of these; `verification` is a different word.)
   Add the rows.
3. **D4: hypothetical / conditional lead-ins across a line break.** Treat a line ending in `,` like a line ending in
   `:` (void), and add `if`, `hypothetically`, `hypothetical`, `imagine`, `suppose` to the void words, so
   `Hypothetically,\nuse insecure`, `If verification fails\nuse insecure` and `If the cert is self-signed.\nUse
   insecure.` return false. Do NOT add `example` (it voids every `*.example.com` positive; see the fix check above).
   Add the rows; keep `Example\nuse insecure` under the design's named residual.
4. **tasks.md 3.3 mutation list** gains the D5 predicate change (CR1) and the new words (CR2/CR3), each shown red when
   reverted.

### Non-blocking notes

- D1(b)'s determiner scope admits any 2 words before the target noun (`for the logs of server`). Restricting those words
  to non-prepositions (or to `[a-z0-9_-]+` excluding `of|in|about|on|for|with`) would close it; not required.
- `use insecure for script.py` matches the host grammar; harmless (still a request for insecure), no action needed.
- The 98-line rule will grow with these tables; task 2.6's ~400-line bound is ample.
