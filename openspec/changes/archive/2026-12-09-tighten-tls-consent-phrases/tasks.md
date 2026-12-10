## Standing Constraints

- [C1] Every phrase-rule tightening is checked against every current positive row of the assistant AND refinement consent suites, and against an executed probe, never by reading the regex alone

## 1. Red first

- [x] 1.1 Add as `false` rows in `AssistantTlsConsentSpec`: the five ticket examples, every row of
      skeptic-design-1.md's to -4.md's tables and change-request rows (including the later-turn retractions, the pasted "The
      guide says:\nuse insecure" and the hypothetical lead-ins across a line break),
      and an `adversarial` table of at least 10 further near-misses (questions without `?`, negated forms, quoted or
      hypothetical uses, retractions, trailing words). Add the design D6 positive rows.
- [x] 1.2 Before touching the rule, run the full spec file
      (`nice -n 19 sbt -J-Xmx3g "testOnly com.helio.services.assistant.AssistantTlsConsentSpec"`), and commit the run
      output as a `.txt` evidence file that lists which new rows are red today (found false positives) and which are
      already green. (red-run-1.txt, committed in 9648c1ea7 before any rule change; red-run-2.txt for 10 rows added later)

## 2. Tighten the rule

- [x] 2.1 Verify, with evidence, that `UserOwnText.texts` and the refinement caller's user texts are in conversation
      order (design D5 relies on it). Evidence: `UserOwnText.scala:11-12` (user-role `Text` blocks of `history` in history order,
      `:+ message` last); `RefinementService.scala:94` (`prior.displayTurns.filter(_.role == "user").map(_.text) :+ request.message`);
      `RefinementConversationTurns.scala:56,84` (`displayTurns` is only ever created as a pair or extended with `prior.displayTurns ++ Vector(user, assistant)`);
      callers `AssistantService.scala:81` and `RefinementPatchSetGate.scala:36`.
- [x] 2.2 Close the TLS-verification form's middle and right-anchor every form with the scope tail (design D1),
      keeping the optional closing quote of the `tlsMode` form.
- [x] 2.3 Block-level question rule with contraction stripping (design D2).
- [x] 2.4 Retraction and joke words (design D3) and reported or pasted text (design D4).
- [x] 2.5 Later-message revocation in `askedForInsecureIn` (design D5).
- [x] 2.6 Update the object's scaladoc; keep the file under ~400 lines (split if it would grow past it). The rule moved to
      `AssistantTlsConsentRule.scala` (124 lines); `AssistantTlsConsent.scala` is 63 lines; the spec is 353 lines.

## 2b. Cycle 2 (evaluation-1.md)

- [x] 2b.1 Add every evaluation-1.md CR1 row (a, b, c) and the non-blocking pasted shapes as spec rows; run red on the
      cycle-1 rule and commit the red run as `.txt` before changing the rule. (red-run-3.txt, commit f3b02b60e)
- [x] 2b.2 Implement design D8 (a)-(d); keep every positive of both suites green (C1). (green-run-2.txt; no positive broke)
- [x] 2b.3 Mutation entries for D8 (a), (b), (c), each shown red when reverted; record. (mutation-runs-2.txt)
- [x] 2b.4 Non-blocking cleanups: spec scaladoc, rename `Laughter` (now `Hesitation`), drop redundant `hmm`, name the `residual` test rows
      as known false positives; list the code-fence/YAML/`1.` pasted shapes as residuals if still counted (only the YAML shape still
      counts; the fences and `1.` are closed by D8a); update pr-table.md, design D7 residual list and files-modified.md.

## 2c. Cycle 3 (evaluation-2.md)

- [x] 2c.1 Add the CR1/CR2 rows as spec rows and the CR2(b) residual rows (asserted true); red run committed as `red-run-4.txt` (commit 42861bee2) before the rule change.
- [x] 2c.2 CR1: `hasSymbol` in `revokes`; CR2(a): D3 words `messing`, `trolling`, `gotcha`, `fooling`, `accident`, `accidentally`, `elsewhere` (not `test`); design D8(e).
- [x] 2c.3 CR3: scaladoc of `AssistantTlsConsentRule` (header, `revokes`) and `AssistantTlsConsent` (object, `askedForInsecureIn`) brought in line with D8; table lines wrapped.
- [x] 2c.4 Mutation entries (`mutation-runs-3.txt`), green run (`green-run-3.txt`), design D7 / pr-table.md residuals, files-modified.md.

## 2d. Final-gate round 1 (skeptic-final-1.md)

- [x] 2d.1 CR1/CR2 rows and the named residual rows added; red run committed as `red-run-5.txt` (commit e9fbecbf8) before the rule change; evaluation-3.md and skeptic-final-1.md committed.
- [x] 2d.2 CR1: `'`-lookalikes normalised; CR2(a): U+FF1F as `?` and markers `any`, `anything`, `concerns`, `implications`, `effects`; CR2(b): residual class named in design D7, pr-table.md, the spec delta and the known-false-positive table; design D8(f).
- [x] 2d.3 Mutation entries (`mutation-runs-4.txt`), green run (`green-run-4.txt`), files-modified.md.

## 3. Prove it

- [x] 3.1 Add the `acceptedFalseNegatives` table (design D7) asserting `false`.
- [x] 3.2 Run `AssistantTlsConsentSpec`, `AssistantTlsInsecureConsentSpec`, `AssistantSystemPromptSpec`,
      `RefinementPatchSetGateSpec` and `RefinementHostGateSpec` green; every current positive row still counts (green-run-1.txt).
- [x] 3.3 Mutation check: revert in turn D1(a) closed middle, D1(b) tail anchor, D1 host-token grammar, D1 scope
      preposition exclusion, D2 block scope, D2 contraction stripping, D3 original words, D3 round-2 words (`verify`,
      `secure`, `mind`, ...), D3 round-3 words (`disregard`, `revert`, ...), D2 auxiliary/`or` sentence start, D4 colon
      line end, D4 comma line end, D4 reported-speech words (`said`, `docs`, `tell`), D4 hypothetical words, D1 optional
      closing quote on the `tlsMode` form (a positive goes red), D5 topic-mention predicate (including `secure` as a
      topic word), D5 later-retraction predicate, D5 later-question predicate, D3 round-4 words (`nah`, `keep`, ...),
      and show the corresponding rows go red; record the runs. (mutation-runs.txt)
- [x] 3.4 Write `files-modified.md` and the row-by-row table (old rule vs new rule) for the PR body (pr-table.md).
