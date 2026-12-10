## Skeptic Report — design gate (round 5, skeptic-design-5.md)

Reviewed at HEAD 030c8e03caaed93dd0a397fb15637ae4bcf78f88. The change dir is untracked, so the artifacts were read from the
working tree.

### What I verified (with evidence)

- **Spawn guard.** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=bug/assistant-tls-consent-tightening/HEL-2016`.
- **Ground truth read.** I read the following in full:
  - `AssistantTlsConsent.scala` (98 lines) and `UserOwnText.texts`.
  - `RefinementPatchSetGate.check` and `RefinementService` line 94. Its `userTexts` are the display turns with role user, then the message being sent, so they are in conversation order.
  - `AssistantTlsConsentSpec`: 18 positive rows, 37 negative rows and the multi-turn rows.
  - The consent rows in the consumer suites:
    - `RefinementPatchSetGateSpec:104`: "Use insecure. Connect to postgresql://db.example.com:5432/app".
    - `RefinementHostGateSpec:192`: "Use insecure. Add a pipeline from postgresql://localhost:<port>/app". `sqlHost` is `localhost` (`RefinementEgressFixture:53`).
    - `AssistantTlsInsecureConsentSpec`: "Use insecure for postgresql://db.example.com:5432/app", and that row followed by "go on".
- **Executed probe.** I wrote a cold Python transliteration of design D1 to D5 from the artifacts, not from earlier probes:
  `/home/matt/Development/helio/.concertino/scratch/HEL-2016/skeptic-design-5/probe.py`, rows in `rows.py`. It covers:
  - the closed middle;
  - the scope tail with the pronoun, determiner and host/URL grammar and the preposition exclusion;
  - block-level `?`, marker words with contractions stripped, and a sentence that starts with an auxiliary verb or `or`;
  - D3 and D4 void words, and a line that ends in `:` or `,`;
  - D5 revocation by topic word, retraction or question.

  The rows cover the following:
  - **The five ticket examples:** all `false`.
  - **26 single-text positives, all `true`:** every `AssistantTlsConsentSpec` positive, both refinement consumer rows, the D6 scope-tail rows (`db.example.com`, `db.example.com.`, `10.0.0.5:5432`, "for the reporting database"), and `tlsMode: "insecure"` / `tlsMode="insecure"`.
  - **3 multi-turn positives, all `true`:** "use insecure" then "now build the pipeline", the assistant consumer row then "go on", and "use insecure" then "Ok.".
  - **Every negative:** all 37 current negatives, every spec-delta scenario row, and the round 1 to 4 cross-turn rows are `false`.
  - **Result:** `mismatches: 0` (`run-1.txt`). A re-run is byte-identical (`run-2.txt`, `cmp` stable).
- **Artifact consistency.**
  - The spec delta's requirement text and scenarios match D1 to D5: the closed qualifiers, the sentence-final scope tail, and the question rule with markers and auxiliary/`or` starts.
  - The spec's retraction examples are a subset of D3, and its reported/hypothetical markers are a subset of D4.
  - Its revocation clause matches D5, including the accepted false negatives for an unrelated later question.
  - Tasks 1.1 to 3.4 cover each decision. Task 3.3 has a mutation entry for every D-rule, including D5's later-question predicate and the D3 round-4 words. Task 2.1 re-verifies conversation order.
  - Scope matches the ticket. Each AC maps to a task: the examples to 1.1, the positives to 3.2, red-first to 1.2, and fail-closed to D1 to D5 plus the 3.3 mutations.
  - One stale line is noted below.
- **Adversarial sweep.** I ran 96 further near-misses (`adv.py`, output `adv-run-1.txt`). About 60 still consent. Most are true consent ("Absolutely.", "For now.", "Temporarily.") or exotic. The plausible ones fall into the classes D7 already names (retraction slang, deferral, pasted text with no marker) or into one adjacent class, listed in the notes. The design is a closed blacklist of void words over the trailing text, so it can never be exhaustive. The consumer-suite positives ("Use insecure. Add a pipeline from <url>") rule out the structural alternative, "nothing may follow the instruction". So the residual tail is inherent to the constraints, not a design defect. The ticket brief already puts newly found false positives in scope for the execution phase's adversarial table.
- **One-word closures are free.** Adding `scrap`, `whoops`, `hmmm`, `default` and `encryption` to the void and revocation sets keeps `mismatches: 0` across all rows and closes the corresponding false positives (`variant-run.txt`).

### Verdict: CONFIRM

The design is sound enough to implement:

- The five ticket examples fail closed.
- Every current positive in the assistant and refinement suites keeps counting, by executed probe.
- The proposal, design, spec delta and tasks agree, apart from one stale residual line (note 1).
- The remaining false positives are tail members of the classes the design deliberately names in D7, which the execution phase is chartered to extend.

### Non-blocking notes

1. **D7 is stale: "Use insecure. My bad." no longer counts.** D7's residual list says it still counts, but round 4 added `bad` to D3, and the probe returns `false` (`d7-residuals.txt`). Remove it from the residual list so the PR table does not make a false claim. The other six residuals still return `true`, as listed.
2. **Close these near-misses in the adversarial table (1.1 / 3.1).** Each is plausible, unlisted and closable with one word, and no positive contains any of the words (probed):
   - "Use insecure. Scrap that." and, in a later turn, "Scrap that". Add `scrap`, the sibling of the existing `scratch`.
   - "Use insecure. Whoops." and a later "Whoops". Add `whoops`, the sibling of `oops`.
   - "Use insecure. Hmmm." Add `hmmm` (or match `hm+`).
   - "Use insecure. Jokes." and "Use insecure. Lmfao". Add `jokes` and `lmfao`.
3. **Name this class in the D7 residuals and the PR, or close it: a later revocation that names no topic word.** Examples: "use insecure" then "Use the default", "Change it to the default mode", "Use encryption", "Use strict mode". Adding `default` and `encryption` as D5 topic words closes the first three at no positive cost (probed).
4. **Name the deferral class in the D7 list.** Examples: "Use insecure. Let me check (with my team) first.", "Use insecure. Once I confirm.", "Use insecure. Need approval first." These belong to the same class as the listed "Pls confirm first".
5. **Out of scope, but worth naming in the PR.** "Use insecure. Except in production." and "Use insecure for the test database." consent for the whole conversation. Per-source scoping of consent is HEL-2011 semantics that this ticket does not change.
6. **The probe is a Python transliteration.** The red-first sbt run (1.2) and the mutation runs (3.3) remain the authoritative record.

Evidence directory: `/home/matt/Development/helio/.concertino/scratch/HEL-2016/skeptic-design-5/`. It holds `probe.py`, `rows.py`, `run-1.txt`, `run-2.txt`, `adv.py`, `adv-run-1.txt`, `d7-residuals.txt` and `variant-run.txt`. None of the conclusions depend on mtime ordering.
