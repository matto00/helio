## Context

`AssistantTlsConsent.asks(text)` (98 lines) normalises a user text block, splits it into sentences on `[.!?]` plus
whitespace or a newline, and returns true when no sentence contains a negation word and either the whole block is the
bare word `insecure` (after lead-ins) or one `?`-free sentence matches an instruction form. Each form is anchored at
the sentence start (after optional lead-ins such as "please", "ok", "go ahead and"), but nothing constrains what
follows the form, and the TLS-verification form admits any two words between the verb and "TLS verification". Two
callers: the assistant (`askedForInsecure`, via `UserOwnText.texts`) and, since HEL-2007, the refinement gate
(`askedForInsecureIn`). Both consume the boolean only. Today `askedForInsecureIn(texts) = texts.exists(asks)`.

Design round 1 (skeptic-design-1.md) probed a literal reading of the first draft and found it closed the five ticket
examples but kept a dozen near-misses. This revision closes those too.

## Goals / Non-Goals

**Goals:**
- The five ticket examples, every row in skeptic-design-1.md's table, and at least 10 further adversarial near-misses
  return no consent; each is recorded red against the current rule where it is red today.
- Every positive row in `AssistantTlsConsentSpec` keeps counting, and the assistant and refinement consent specs
  (`AssistantTlsInsecureConsentSpec`, `RefinementPatchSetGateSpec`, `RefinementHostGateSpec`) stay green.

**Non-Goals:**
- No NLU, no model call, no parser. The rule stays a small deterministic set of word tables and anchored regexes.
- No change to the bare-word reply, the refusal text, the ask instruction, `check`, or the callers' code.
- No API, schema, migration or frontend change.

## Decisions

### D1: Closed instruction shape: closed middle, sentence-final with a closed scope tail

(a) **Closed middle.** The TLS-verification form's free window `(?:\S+\s+){0,2}?` is replaced by at most 2 words from a
closed qualifier set: `the`, `server`, `server's`, `ssl`, `tls`, `its`, `this`, `that`, `database`, `db`. So "skip the
TLS verification", "turn off TLS verification", "disable certificate verification" still match, while "disable
warnings about TLS verification", "Skip explanation of TLS verification", "skip explaining TLS verification", "Turn off
logging of TLS verification" and "bypass errors in TLS verification" do not.

(b) **Sentence-final with a closed tail.** After any instruction form the rest of the sentence must match
`Tail = (?:\s+for\s+<Scope>)?\s*[.!]*$`, with `<Scope>` one of:

- a pronoun: `it`, `this`, `that`, `this one`, `that one`;
- a determiner (`this|that|the|my|our|its`) followed by at most 2 words, none of them a preposition (`of`, `in`,
  `about`, `on`, `for`, `with`, `to`, `from`), and then a target noun (`database|db|source|connection|server|host`,
  optionally plural), so "for the logs of server" does not match;
- a host or URL, matched before the closing punctuation: either `scheme://` followed by non-whitespace, or a dotted
  host shape `label(.label)+` (labels `[a-z0-9-]+`) whose last label is at least 2 letters or which is a dotted IPv4
  quad, with an optional `:port` and `/path`. So `db.example.com`, `db.example.com.`, `10.0.0.5:5432` and
  `postgresql://db.example.com:5432/app` match, while `brevity.`, `now.`, `testing.` and `e.g.` do not.

The `tlsMode: "insecure"` form keeps its optional opening quote and additionally admits an optional closing `"` before
the tail, so `tlsMode: "insecure"` and `tlsMode="insecure"` keep counting (round-1 non-blocking note).

Anything else after the form (another noun, ", which is safer", " - what are the risks", "or keep verify", "now",
"please", "for testing") voids the sentence.

### D2: A question anywhere voids the block

A text block containing `?` anywhere, or a question-marker word in any sentence, never consents, the same block-level
semantics negations already have (round-1 CR1). Marker words: `which`, `whichever`, `what`, `whatever`, `how`,
`whether`, `why`, `when`, `where`, `who`, `should`, `could`, `would`, `safe`, `safer`, `safest`, `risk`, `risks`,
`risky`. A word matches after stripping a trailing contraction (`'s`, `'re`, `'d`, `'ll`, `'ve`), so `what's`,
`how's`, `who'd` match (round-1 CR2). A sentence whose first word (after the lead-ins) is an auxiliary verb (`is`,
`are`, `am`, `was`, `were`, `do`, `does`, `did`, `can`, `will`, `shall`, `may`, `might`, `must`, `have`, `has`) or
`or` opens like a yes/no or alternative question and also voids the block (round-3 CR2: "Use insecure for it. Is that
ok", "use insecure for it. or keep verification"). No current positive or consumer row contains `?`, any marker, or a
sentence starting with one of these words.

### D3: More retraction and joke words void the block

Added to the block-level void set (today's `NegationWords`, renamed to cover retractions; same matching): `nevermind`,
`forget`, `cancel`, `cancelled`, `canceled`, `actually`, `joking`, `joke`, `jking`, `lol`, `haha`, `hahaha`, `lmao`,
`hehe`, `wait`, `ignore`, `undo`, `retract`, `instead`, `rather`, `unless`, `oops`, and (round-2 CR2, so a request
for verification inside the same block voids it, consistently with D5 across blocks) `verify`, `verified`, `secure`,
`enable`, `enabled`, `mind`, `second`, `thought`, `thoughts`, `hold`, `hmm`, and (round 3 CR3) `disregard`,
`revert`, `strike`, `back`, `testing`, `sarcastic`, and (round 4 CR2/CR3) `nah`, `bad`, `hang`, `pause`, `abort`,
`maybe`, `unsure`, `idk`, `think`, `keep`, `reconsidering`, and (round 5 notes) `scrap`, `whoops`, `jokes`, `lmfao`,
and any word matching `hm+` (`hm`, `hmm`, `hmmm`). "never mind" is already voided by `never`.
`verification` is a different word and is NOT added (it is part of the positive forms).

### D4: Reported or pasted text voids the block

A block voids when any line ends with `:` or `,` (pasted, reported or conditional text follows: "The guide
says:\nuse insecure", "Hypothetically,\nuse insecure"), or when any word is a reported-speech or hypothetical marker:
`say`, `says`, `said`, `told`, `tell`, `wrote`, `writes`, `according`, `quote`, `quoted`, `pasted`, `docs`,
`documentation`, `guide`, `tutorial`, `if`, `hypothetically`, `hypothetical`, `imagine`, `suppose` (round-2 CR3:
"If verification fails\nuse insecure", "If the cert is self-signed.\nUse insecure."). `example` is deliberately NOT a
marker: it would void every `*.example.com` host positive. (`tell` covers "just tell me what failed"
and "tell me if I should"; a false negative such as "Use insecure, the docs are wrong" is acceptable.) Round-1 CR6(b).

### D5: A later user message about TLS that does not consent revokes an earlier one

Today `askedForInsecureIn(texts) = texts.exists(asks)`, so "Use insecure" then, in a later turn, "Nevermind, keep
verify" still consents. New rule (round-2 CR1, the simpler and stricter predicate): let `i` be the index of the last
consenting text; consent holds only when no later text mentions the topic (a word starting with `insecure`, `secure`,
`tls`, `ssl`, `cert`, `verif`, `encrypt`, or equal to `tlsmode` or `default`; round-5 note: "Use the default", "Use
encryption"), contains any block-void negation or retraction word (the
negation set plus D3, and any `n't` contraction; round-3 CR1), or is a question by D2 (a `?`, a D2 marker word after
contraction stripping, or a sentence starting with an auxiliary verb or `or`; round-4 CR1). So "Turn TLS verification
back on", "Enable TLS verification", "Keep SSL verification on", a bare "Nevermind.", "Cancel that.", "No, don't." or
"jk", and "what are the risks", "which is safer" or "is that safe?" in a later turn all revoke, while "now build the
pipeline", "Ok." and "go on" do not. Texts are in conversation order (verified in skeptic-design-2.md for both
`UserOwnText.texts` and the refinement `userTexts`, which end with the message being sent); the executor re-verifies
and records the evidence. This narrows HEL-2011's "one request covers the rest of the conversation" to "...unless a
later user message mentions TLS, certificates, verification or `insecure`/`secure` without itself consenting". It only
removes positives, so it is within the owner's fail-closed rule; it is named in the spec and the PR. Round-1 CR6(a).

### D6: Verification by table rows, red first

The ticket examples, every row of skeptic-design-1.md's table, and at least 10 further adversarial near-misses are
added as `false` rows first, and the run is recorded red (committed as `.txt`) before the rule changes; the record
lists which rows are red today (a found false positive) and which are already green. Positive rows are added for the
scope tails (`db.example.com`, `10.0.0.5:5432`, "for the reporting database", trailing period after a host) and for
the D5 earlier-turn case that must still consent ("use insecure", then "now build the pipeline").

### D7: Accepted false negatives are listed, not loosened

A `acceptedFalseNegatives` table asserts `false` for reasonable requests the new rule rejects, at least: "use insecure
now", "use insecure please", "Actually, use insecure", "go with insecure, thanks", "use insecure for both", "use
insecure for localhost", "Use insecure. What's next?", "Use insecure, the docs are wrong", "Use insecure. Keep it
secure otherwise.", "Use insecure for it. Is the table loaded yet", and (D5) "use insecure" followed later by "the TLS
error is gone now", by an unrelated "no, use the other table", or by an unrelated question such as "is the orders
table loaded yet"; "Use insecure. I think that's right." and "Use insecure, keep the rest as is." (D3 `think`,
`keep`). They are listed in the PR.

Residual near-misses still counted after this change, listed in the PR rather than chased (rounds 3-5, re-checked after D8):
deferrals of three or more words ("Use insecure. Pls confirm first", "Let me check first", "Once I confirm", "Need approval
first", "Ask my manager first.", "Run it by me first.", "After I double-check the certs.", "Pending sign-off from security.");
a retraction or joke sentence of three or more words with no listed word, in the same block or a later turn ("Use insecure.
That was a test message.", "Just pulling your leg.", later "that was a test message"); a question of three or more words with
no `?`, no marker word and no opener ("Use insecure. Elaborate on the impact", later "elaborate on the impact"); conditionals and
pasted lead-ins on their own line with no colon or comma ("In case verification fails\nuse insecure", "Once verification
fails\nuse insecure", "ChatGPT suggested this\nuse insecure"); a later revocation naming no listed topic or retraction word and of three or more words ("Use strict mode"); and
pasted configuration whose lines are long and carry no colon/comma line end or reported word ("host: db.example.com" then
"tlsMode: insecure"). D8 closed "Sorry, wrong chat.", "Belay that.", "Psych.", "Correct me", "Example\nuse insecure", the
code-fence and "1. use insecure" shapes. The executor re-checks each listed residual in sbt and moves any that no
longer counts out of this list. Out of scope (HEL-2011 semantics, unchanged): consent is per conversation, not per
source, so "Use insecure. Except in production." and "Use insecure for the test database." cover every source in the
conversation.
The ask instruction tells the user to reply with the bare word `insecure`, which always counts.

### D8: Short, symbol or emoji follow-ups void the block (evaluation-1.md CR1)

A word list can never enumerate every retraction, joke or bare question ("Typo.", "Retracted.", "😂", "/s", "Any
downside", "Wdyt"). The common shape is structural: a SHORT sentence after the instruction. So, in addition to D2-D4:

- (a) A text block voids when any sentence other than the consenting instruction sentence has fewer than 3 words
  (counted on `WordSplit`), or has no letter at all. The block's own bare-word reply `insecure` (whole block) is
  unaffected. Refinement positives ("Use insecure. Add a pipeline from <url>", "Use insecure. Connect to <url>") have
  longer trailing sentences and keep counting; "Use insecure. Thanks." becomes an accepted false negative.
- (b) A text block voids when it contains any emoji or pictograph code point (Unicode category `So`, or in the
  emoticon/pictograph/supplemental-symbol blocks), or an emoticon/sarcasm token from a closed set (`/s`, `:p`, `:-p`,
  `;)`, `;-)`, `:)`, `:-)`, `:d`, `xd`).
- (c) D5: a later text with fewer than 3 words revokes unless the whole text (lower-cased, trailing `.`/`!` removed) is
  in a closed continuation set: `ok`, `okay`, `go on`, `yes`, `sure`, `continue`, `proceed`, `go ahead`, `thanks`,
  `thank you`, `done`. So a later "Typo." or "Retracted." revokes, while "go on" and "Ok." keep consenting.
- (d) Cheap word additions for the evaluator's longer rows: D3 `retracted`, `cancelling`, `canceling`, `delete`,
  `reverse`, `withdrawn`, `withdraw`, `ignored`, `mistake`, `typo`, `wrong`; D2 markers `wdyt`, `downside`, `downsides`,
  `tradeoff`, `tradeoffs`, `dangerous`, `pros`, `cons`.

- (e) Cycle 3 (evaluation-2.md): D5 also revokes on a later text containing an emoji or emoticon token of any length (`hasSymbol`,
  the same check D8b applies in one block), so "you fell for it 😂" after a request revokes; accepted false negative "great, now
  build it 🚀". D3 gains `messing`, `trolling`, `gotcha`, `fooling`, `accident`, `accidentally`, `elsewhere` (not `test`: it would void
  "for the test database"). The class "a retraction or joke sentence of three or more words, in the same block or a later turn,
  with no listed word" ("Use insecure. That was a test message.", "Just pulling your leg.") is a named residual in D7, because a
  word list can never close it.
- (f) Final-gate round 1 (skeptic-final-1.md): `'`-lookalikes U+0060, U+00B4, U+02BC, U+2018, U+2032 are normalised to `'` with U+2019, so
  "don´t" is an `n't` contraction; the fullwidth question mark U+FF1F counts as `?`; D2 markers gain `any`, `anything`, `concerns`,
  `implications`, `effects`. The class "a question of three or more words with no `?`, no marker and no opener, in the same block or a
  later turn" ("Use insecure. Elaborate on the impact") stays a named D7 residual, as do conditionals on their own line ("In case
  verification fails\nuse insecure", "Once verification fails\nuse insecure", with the deferrals) and broader pasted text ("ChatGPT
  suggested this\nuse insecure").

Each part is checked against every current positive row of both suites (C1), and each gets a mutation entry.

## Risks / Trade-offs

- [More false negatives] → acceptable by the owner rule; the bare-word reply remains the guaranteed path, and D7
  makes the cost visible.
- [Word tables grow into NLU] → every table is a closed set in one object; extending one needs a spec row.
- [D5 changes HEL-2011's "one request covers the rest"] → only ever removes consent; named in the spec delta and PR.
- [Refinement surface] → same rule, so the refinement suites are rerun; their positive rows ("Use insecure. Add a
  pipeline from <url>", "Use insecure. Connect to <url>") contain no marker, `?`, colon line end or reported word.
- [Residual] a user who pastes text with no colon line end and no reported word ("use insecure" alone on a pasted
  line) is indistinguishable from typing it; accepted, as HEL-2011 already accepted.

## Gate-Chain Implications Checklist

Not applicable: no `.husky/**` or hook-invoked script is touched.
