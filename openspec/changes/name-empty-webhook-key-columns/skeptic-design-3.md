## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed on `7f70e1a4d3bf278643698cee54577e07ba892f26` plus the uncommitted revision of the six plan files. Read only: no server, suite or probe was run; conclusions about behaviour are from reading the code.
`prior-reports.sh` answered `READY count=2`; I read both reports in full. `openspec validate name-empty-webhook-key-columns --strict`: valid.

### What I verified (with evidence)

**The new rule for `first` loses no row wrongly**
- `RowKeyDecision.keepAll` stores every row and leaves out none, so D3 for `first` is the present branch without its `key.keep == RowKeep.Last` condition (`DataSourceRowAppendOps.appendRows`). Rows are left out only once `seen` holds every column.
- "When `first` leaves out a whole delivery ... nothing is written" still holds. A row is left out only for an equal hash, and an equal hash means the stored row is filled in the same columns, so they were counted when it was stored or when the key was set.
  The one exception is a key set before this release (no list): such a delivery leaves the list missing, and the next one adds rows. That is the safe side, and the flag is off.
- From the delivery that brings the last missing value, rows empty in that column are compared again, also with the piled-up ones, and `first` drops them for good. The plan says so ("At the first value"; the risk "One stray value ends the protection") and it is what the owner
  was asked ("until each key column has had a value").

**Leftovers of the old rule**
- None as a rule in `proposal.md`, `design.md`, `spec.md`, `texts.md` or `ticket.md`. Task 3.6 still says "left out as before", but 5.1 names it as replaced.
- In the code and documents still to change: the condition above, `README.md` ("`first` leaves rows out as before"), `SKILL.md` ("`last` replaces nothing"), the schema description ("and the newest row is kept"), `meanwhile` in `webhookKeyColumnNotice.ts`, `earlierRepeat` and `draftAddsAll` in
  `WebhookDuplicatesPanel.tsx`, `replacesNothing` in `WebhookDeliverySection.tsx`. Tasks 5.2 and 5.3 cover all of them.

**Texts**
- Rows 1 to 6 of `texts.md` are true under the new rule. The two existing sentences are true for either `keep` when the key is treated as absent: `repeatText(sender, undefined, skip)` also drops "Rows without a key are added twice." and "The newest row is the last to arrive".
- One more sentence, in the edit form, is not true under the rule and the plan does not know it: change request 1.

**Spec**
- The ADDED and MODIFIED requirements agree with each other on `first`. The unchanged requirements ("Part of a key is missing", "No value in the key column", the counts) do not contradict them. `webhook-ingest-source` says "added twice when neither is used", which does not say "only".

**Task 5.4**
- Right that the case has the same fault and must join the lock-held run. HEL-2337's design (D5) and its round-1 probe found a reset with zero bytes and `Complete(400)` from the route for it; its final evaluation found no fifth case.
  `refused(..., mayClose = true)` then still judges the route's own answer, so nothing else is loosened.
- Not right that it can be done just "the way the three others do": change request 2.

### Stated selection criterion

For the reading of "has had a value" (D1): "A row is never deleted under D1 that is kept today." Against "no stored row has one now": "A sender that stops filling a column would switch replacing off on the day the last filled row is dropped, up to 10,000
rows later, though the owner sees a column that worked: the ticket's "Must not"." For the place (D2): "no migration".

### Prior change requests

- skeptic-design-1.md #1: "**D4: the API can name a column of the old key after a change of key.** ... Specify that the key columns and `keyColumnsWithValue` (and the row count for "holds rows") are read by ONE statement: the summary statement in `DataSourceWebhookOps.webhookTokenStatus` can join
  `data_sources` for the config. Name this in tasks 1.4 and 3.4 or 3.5." — RESOLVED (D4 "come from ONE statement"; tasks 1.4, 3.4; built so in `webhookTokenStatus`, with a LEFT JOIN).
- skeptic-design-1.md #2: "**D5, task 3.8: the page can warn about a column that is no longer in the key.** ... Specify that the page uses only listed columns that are in the source's present `rowKey.columns` (none when there is no key), in the one pure function that both the notice and the two
  sentences use, with a jest case for a save whose status read fails." — RESOLVED (D5 "One pure function gives the columns to name"; `columnsWithoutValue`; task 3.8).
- skeptic-design-1.md #3, first argument: "It now demands "added twice" while the newest row is kept and a column has never had a value, but still demands without exception ... Add the exception to those two sentences." — RESOLVED (spec: "While a key column has never had a value, the page SHALL say neither,
  since nothing is replaced"; it now covers either `keep`).
- skeptic-design-1.md #3, second argument: "`repeatText` is shown in two places on the page ... Say what the edit form shows when the draft's columns are the saved ones and one has never had a value, and when they differ ... and make the spec match. Cover the unchanged draft in task 3.8." — RESOLVED for `repeatText`
  (D5, spec, task 5.3). Change request 1 below is about another sentence of the form.
- skeptic-design-1.md #4: "**AC 1 is narrowed without saying so.** ... State there that AC 1 is read as "has never had", what is therefore not named, and why, and have it go to the driver with the texts" — RESOLVED in the artifact (acceptance table, first row). The event log still holds no record of the sending.
- skeptic-design-2.md: CONFIRM, no change requests. Of its notes, the LEFT JOIN and the wording "in the key column "shpo" or "ordr"" were taken in.

The owner's three answers reached me through `ticket.md` and the session's background; the run's `events.jsonl` has no `escalation.answered` for them. No earlier change request rests on them.

### Criterion drift

Unchanged: the same sentences as in rounds 1 and 2. The rule now covers `first` too. That is added scope from the ticket, and D1's ground holds for it: no row is left out that is stored today.

### Verdict: REFUTE

Both are small. The rule, the spec and the API part need no change.

### Change Requests

1. **D5, `texts.md`, task 5.3: the edit form keeps a sentence that is not true under the new rule.** `WebhookDuplicatesPanel.tsx:224` shows "New rows are compared with the stored ones." whenever the draft names a column. While the draft's columns are the saved ones and one of them has never had a value, no new
   row is compared with anything, with either `keep`, before and after Save. The sentence directly above it then says "its rows are added twice.", so the form contradicts itself. (It was already so for `last`; rounds 1 and 2 missed it.) Say in D5 and in the "Existing sentences" part of `texts.md` that this sentence is left out in
   that state, on the same condition as the repeat sentence, and stays with other columns. No new words are needed. Add it to the red jest cases of 5.3 for both choices of `keep`.

2. **Task 5.4: accepting a closed connection only on the read leaves the case able to fail.** `mayClose` catches a reset in `readToEnd` only. In the three present cases nothing is sent after the bytes that make the server close. Here something is: `chunked` writes the body in pieces of 1,024 and then `0\r\n\r\n` in a separate write, and the
   limit of 4,096 is passed by the fifth piece. If the test thread is held up between those two writes, the server may have closed already, and the last write fails outside the tolerated place ("Broken pipe" or a reset). I read this from the code and did not reproduce it. It is rare, but rare CI failures are what this
   task is to end. Say in 5.4 that this case sends all its chunks and the end mark in ONE write, so that the read stays the only place where the close can be seen. Do not tolerate failed writes. Also name in 5.4 the comments that become false: the class comment ("Those three cases accept ...", ""5,000 chunked bytes" ... stays strict") and the
   one on `closable` ("The three requests ..."), and that the case moves into `closable`, so it no longer runs in the strict list.

### Non-blocking notes

- Spec, "Form and page say what a repeat does": "While a key column has never had a value, the page SHALL say neither" read literally also covers a source with a key and no rows, where the page does say it (D4 and the last risk, on purpose). "While the page names a key column" would match both.
- `proposal.md`, last risk in `design.md` and `texts.md` agree on that empty source; no change needed there.
- The roll-out risk says the older instance "replaces as today while it serves"; with `first` it also leaves out. Only a word; the flag is off.
- `evidence/mutation-10-11-...first-adds.txt` and `mutation-12-13-...first-added-twice.txt` mutated toward what is now the rule. Say in `changed-files.md` that they belong to the state before the scope note, so a reader does not take them as proof against it.
- Task 3.6 is ticked for behaviour that 5.1 reverses. Mark it as superseded when 5.1 is done.
- Task 4.2 is still open; the evaluator's look predates the new texts for `first`, so rows 3 to 6 need one more look.
