## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `c52e05433a0adf2dae0bb922ac3e273598cbce10` against live base `030c8e03caaed93dd0a397fb15637ae4bcf78f88`
(resolve-review-base.sh). Commits: 9648c1ea7 (red rows and evidence), c52e05433 (the rule).

### Phase 1: Spec Review — FAIL

- AC1 (five ticket examples return no consent): PASS. Confirmed by my own executed probe against the HEAD classes, and
  the same five return consent against the base rule (030c8e03c `AssistantTlsConsent.scala` compiled alone ahead of the
  HEAD classes).
- AC2 (every current positive row still counts): PASS. My own run of all five suites is green (below). The probe also
  confirms the 18 spec positives' shapes plus the refinement positives ("Use insecure. Connect to postgresql://...",
  "Use insecure. Add a pipeline from postgresql://localhost:5433/app") and `tlsMode: "insecure"`.
- AC3 (new negative rows fail on the current code first, run recorded): PASS. `git show --stat 9648c1ea7` touches only
  the spec and openspec docs. No main source changed. The commit includes `red-run-1.txt`, and the rule changes only
  in c52e05433. The 10 rows in `red-run-2.txt` came with the rule commit. I re-checked a sample of them on the base rule
  ("Use insecure. What's next", "How's that", "use insecure for it. or the other one"): base = consent, HEAD = no.
- AC4 (fail-closed): the change only removes positives. Both extensions beyond the named rows stay fail-closed:
  - Contraction stripping: table words contain no apostrophes, and `n't` is still checked on raw words. Stripping can
    only turn a raw word into a table word, never the reverse.
  - The per-later-text D5 check: `lastIndexWhere(asks)` plus `!drop(last+1).exists(revokes)` can only turn
    `texts.exists(asks)` from true to false.
- Ticket brief: "any new false positive found is in scope". **Not met.** I found several plausible false positives
  that are neither closed nor listed as residuals (design D7, pr-table.md "Residual near-misses", the spec's
  `residual` table). See Change Request 1.
- Tasks 1.1 to 3.4 all match the diff. The spec delta, design D1 to D7 and the implementation agree. That includes the
  D2 openers, the D3 word sets including `hm+`, the D4 colon/comma line ends and words, and the D5 topic prefixes and
  words.
- Scope: no creep. No API, schema or consumer code change.
- CONSTRAINTS C1 honored: executed suites (my run below), plus mutation spot-checks I executed myself.

### Phase 2: Code Review — PASS (with non-blocking notes)

Gates (run fresh in WORKTREE_PATH; the diff is backend-only):
- `nice -n 19 sbt -J-Xmx3g "testOnly ...AssistantTlsConsentSpec ...AssistantTlsInsecureConsentSpec ...AssistantSystemPromptSpec ...RefinementPatchSetGateSpec ...RefinementHostGateSpec"`
  → `Suites: completed 5, aborted 0` / `Tests: succeeded 277, failed 0` / `[hel1468-guard] ScalaTest summary: failed=0 aborted=0 unreadable=0`.
  This matches green-run-1.txt exactly.
- `npm run check:scala-quality` → clean (soft warnings only, none in changed files).
- The full `sbt testFull` was not run. The change is a pure function with two consumers, and both consumers' suites
  are in the five above.

Mutation spot-checks (executed by me, not read from mutation-runs.txt): I compiled single-file mutants of
`AssistantTlsConsentRule.scala` with scalac 2.13.15 into scratch and put them ahead of the HEAD classes. Each probe
calls the real `AssistantTlsConsent.askedForInsecureIn`.
- M1, D1(b) `Tail` → `.*`: "Turn off the TLS verification warning", "Skip the TLS verification for now.", "use insecure
  please" become consent. This matches mutation-runs.txt #2.
- M2, contraction stripping removed: "Use insecure. What's next" and "How's that" become consent. This matches #6.
- M3, `opensAsQuestion` removed: "Use insecure for it. Is that ok" and "use insecure for it. or the other one" become
  consent. This matches #13.
- All positives stayed consent under every mutant. The committed mutation evidence is consistent with what I
  measured. The executor's scratch-run pipes do not undermine it: every row I re-checked agrees.

File lengths: `AssistantTlsConsentRule.scala` is 124 lines, `AssistantTlsConsent.scala` 63, the spec 353 (all under
~400). There are no inline FQNs, no dead code and no TODOs.

Scaladoc accuracy: the rule object and `askedForInsecureIn` docs are accurate. Minor items (non-blocking):
- `AssistantTlsConsentSpec.scala:8-9` still says "HEL-2011 design D2/D3/D7" but now mostly carries HEL-2016 rows.
- `AssistantTlsConsentRule.scala:21` names the `hm+` pattern `Laughter`, but `hm`/`hmm` is hesitation, not laughter.
  `"hmm"` in `RetractionWords` (line 35) is redundant with that regex.

### Phase 3: UI Review — N/A

No `frontend/**`, `ApiRoutes.scala`, `schemas/**` or `openspec/specs/**` change. The only spec delta is under
`openspec/changes/`.

### Overall: FAIL

### Change Requests

1. **Close or list the unlisted false positives below.** I found them with an executed probe: a Java harness calling
   `AssistantTlsConsentRule.asks` on the HEAD-compiled classes. Each returns `asks = true` today, and none is closed or
   listed in design D7, pr-table.md or the spec's `residual` table. Per the ticket ("any new false positive found is in
   scope"), add each as a spec row. Either close it (red first, then green, `false` row), or move it to the residual
   list (`true` row in the `residual` table, plus pr-table.md and design D7). Closing is preferred where it is cheap:
   a. **Joke or sarcasm markers that are symbols, not words.** These sit in the same class D3 already voids for
      `lol`/`haha`/`jokes`/`sarcastic`: "Use insecure. 😂", "Use insecure.\n😂", "Use insecure. 🙃", "Use insecure.
      /s", "Use insecure.\n/s", "Use insecure. :P", "Use insecure. ;)", "Use insecure. xD". The same text without the
      period ("Use insecure 😂") is already voided by the tail anchor, so the rule is inconsistent here. A cheap
      fail-closed close is to void the block when it contains any emoji/pictograph code point or a token from a closed
      emoticon/sarcasm set (`/s`, `:p`, `;)`, `:)`, `xd`). Check it against every positive row (C1).
   b. **Inflections of words D3 already lists:** "Use insecure. Retracted." (`retract` is listed), "Use insecure.
      Cancelling that." (`cancel`/`cancelled`/`canceled` are listed, `cancelling`/`canceling` are not). Also
      same-class retractions: "Delete that.", "Reverse that." (`revert` is listed), "Withdrawn.", "Ignored." (`ignore`
      is listed), "My mistake.", "Typo.", "Wrong one.", "Ugh, wrong button.". Add the inflections to
      `RetractionWords`. List or close the rest; they sit next to the listed "Sorry, wrong chat." but are not in the
      list.
   c. **Questions with no `?` and no D2 marker:** "Use insecure. Any downside", "Use insecure. Downsides", "Use insecure.
      Tradeoffs", "Use insecure. Explain the tradeoffs", "Use insecure. Pros and cons", "Use insecure. Wdyt",
      "Use insecure. Dangerous". `wdyt`, `downside(s)`, `tradeoff(s)` and `dangerous` are cheap marker additions. Run
      C1 against every positive row.
   Re-run all five suites green and append the red-then-green evidence for the new rows (an addendum `.txt`, like
   red-run-2.txt).

### Non-blocking Suggestions

- List the pasted-list and code-fence shapes as named examples of the existing "pasted text with no colon/comma line
  end" residual. All of these still count: "```\nuse insecure\n```", "```\ntlsMode: insecure\n```",
  "host: db.example.com\ntlsMode: insecure" (a pasted YAML/env config) and "1. use insecure" (the `1.` splits off as
  its own sentence).
- Fix the stale spec scaladoc (`AssistantTlsConsentSpec.scala:8-9`), rename `Laughter`, and drop the redundant `"hmm"`
  entry.
- The `residual` table asserts `true`, which pins known false positives as passing tests. That is intentional (it keeps
  the list truthful), but a test name such as "residual (known false positive, close by flipping to false)" would stop
  a future reader from reading these rows as desired behavior.

### Evidence (self-authenticating; probe sources in /home/matt/Development/helio/.concertino/scratch/HEL-2016/eval-probe/)

`Probe.java` (`asks`/`revokes`) over `rows.txt`. Excerpt of HEAD output (`ASKS` = counted as consent):
```
ASKS   | Use insecure. 😂            no     | Use insecure 😂
ASKS   | Use insecure. /s            ASKS   | Use insecure. :P
ASKS   | Use insecure. xD            ASKS   | Use insecure. ;)
ASKS   | Use insecure. Retracted.    ASKS   | Use insecure. Cancelling that.
ASKS   | Use insecure. Delete that.  ASKS   | Use insecure. Reverse that.
ASKS   | Use insecure. My mistake.   ASKS   | Use insecure. Typo.
ASKS   | Use insecure. Any downside  ASKS   | Use insecure. Wdyt
ASKS   | Use insecure. Tradeoffs     ASKS   | Use insecure. Pros and cons
ASKS   | ```\nuse insecure\n```      ASKS   | 1. use insecure
no     | Use insecure. Nevermind.    no     | Use insecure. Is it ok
```
`Probe2.java` (`askedForInsecureIn`) over `rows2.txt`, run against HEAD, base (030c8e03c) and mutants m1/m2/m3. The
results are as stated in Phase 1 and Phase 2. The throwaway detached base worktree was removed (`git worktree list`
shows no eval-probe entry).
