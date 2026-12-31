## Skeptic Report — design gate (round 4, skeptic-design-4.md)

Reviewed on `7f70e1a4d3bf278643698cee54577e07ba892f26` plus the uncommitted revision of the six plan files. Read only: no server, suite or probe was run; conclusions about behaviour are from reading the code.
`prior-reports.sh` answered `READY count=3`; I read all three reports in full. `openspec validate name-empty-webhook-key-columns --strict`: valid.

### What I verified (with evidence)

**The rule for either `keep` (D3)**
- `DataSourceRowAppendOps.appendRows`: `unseen` is `key.keep == RowKeep.Last && !key.columns.forall(...)`. Dropping the first condition gives D3. `RowKeyDecision.keepAll` stores every index, removes nothing, and answers 0 for `leftOut` and
  `replaced`; `withoutKey` is counted as before. It is still a `Decision`, so `keptOf` stores the hashes.
- The state is read under the source lock and joined with this delivery's names before the decision, so the delivery that brings the last missing value is already compared. This matches the spec ("From the delivery that brings the last missing value on").
- "When `first` leaves out a whole delivery ... nothing is written" holds. A first value in a column gives a hash no stored row has, so such a delivery always stores a row and its names with it.
- No row is left out or removed that is kept today.

**Page (D5) against the code**
- The three places that look at `keep` are `earlierRepeat` and `draftAddsAll` in `WebhookDuplicatesPanel.tsx` and `replacesNothing` in `WebhookDeliverySection.tsx`. Tasks 5.3 and D5 cover all three. With the key treated as absent, `repeatText` answers "its rows are added twice."
  and drops "Rows without a key are added twice." and the "last to arrive" sentence, which is true for either choice.
- The edit form's other sentences ("Changing these removes no stored row.", the two about delivery ids, the hints in `DedupeFields.tsx`) stay true in this state. So do "rows added" and the texts of `WebhookStoredRowsPanel.tsx`.
- `texts.md`: each text is true for its state, and the table covers every combination of `keep`, one or several columns, some or all empty.

**Spec**
- The ADDED and MODIFIED requirements agree for `first`. The unchanged requirements (hash rules, repeated deliveries, counts) do not contradict them. "added twice only without a key, or while the source holds rows and a key column has never had a value" matches the empty source,
  where the page still says what the settings do (last risk in `design.md`).

**Docs still with the old rule**
- `domain/connectors/README.md:87-90`, `SKILL.md:55` and the description in `webhook-token-status-response.schema.json` still give the old rule. Task 5.2 names all three.

**Task 5.4**
- HEL-2337's evidence (`mutations-webhook.txt`) shows this case ending in "Connection reset" on a read while the database is held, and its first design report shows the route's own answer is `Complete(400)`. `chunked` has this one caller, so changing it touches no other case.
- The request head goes out first, but the head alone cannot make the server close. After the one body write nothing more is sent, so the read is the only place where the close shows.

### Stated selection criterion

For the reading of "has had a value" (D1): "A row is never deleted under D1 that is kept today." Against "no stored row has one now": "A sender that stops filling a column would switch replacing off on the day the last filled row is dropped, up to 10,000
rows later, though the owner sees a column that worked: the ticket's "Must not"." For the place (D2): "no migration".

### Prior change requests

- skeptic-design-1.md #1: "**D4: the API can name a column of the old key after a change of key.** ... Specify that the key columns and `keyColumnsWithValue` (and the row count for "holds rows") are read by ONE statement: the summary statement in `DataSourceWebhookOps.webhookTokenStatus` can join
  `data_sources` for the config. Name this in tasks 1.4 and 3.4 or 3.5." — RESOLVED (D4 "come from ONE statement"; tasks 1.4 and 3.4; the query in `webhookTokenStatus` reads `ds.config` and the list with the row count, by LEFT JOIN).
- skeptic-design-1.md #2: "**D5, task 3.8: the page can warn about a column that is no longer in the key.** ... Specify that the page uses only listed columns that are in the source's present `rowKey.columns` (none when there is no key), in the one pure function that both the notice and the two
  sentences use, with a jest case for a save whose status read fails." — RESOLVED (D5 "One pure function gives the columns to name"; `columnsWithoutValue`, used in both components; task 3.8).
- skeptic-design-1.md #3, first argument: "It now demands "added twice" while the newest row is kept and a column has never had a value, but still demands without exception ... Add the exception to those two sentences." — RESOLVED (spec: "While the source holds rows and a key column has never had a value,
  the page SHALL say neither, since nothing is compared").
- skeptic-design-1.md #3, second argument: "`repeatText` is shown in two places on the page ... Say what the edit form shows when the draft's columns are the saved ones and one has never had a value, and when they differ ... and make the spec match. Cover the unchanged draft in task 3.8." — RESOLVED
  (D5 and the spec cover both cases; tasks 3.8 and 5.3).
- skeptic-design-1.md #4: "**AC 1 is narrowed without saying so.** ... State there that AC 1 is read as "has never had", what is therefore not named, and why, and have it go to the driver with the texts" — RESOLVED in the artifact (acceptance table, first row). The event log holds no record of the sending.
- skeptic-design-2.md: CONFIRM, no change requests.
- skeptic-design-3.md #1: "**D5, `texts.md`, task 5.3: the edit form keeps a sentence that is not true under the new rule.** ... Say in D5 and in the "Existing sentences" part of `texts.md` that this sentence is left out in that state, on the same condition as the repeat sentence, and stays with other columns.
  No new words are needed. Add it to the red jest cases of 5.3 for both choices of `keep`." — RESOLVED (D5: ""New rows are compared with the stored ones." is left out on that same condition"; `texts.md`, "Left out in the edit form on the same condition"; task 5.3: "for either `keep`, the edit form
  included, where ... is left out on the same condition (red)").
- skeptic-design-3.md #2, first argument: "Say in 5.4 that this case sends all its chunks and the end mark in ONE write, so that the read stays the only place where the close can be seen. Do not tolerate failed writes." — RESOLVED (task 5.4: "it sends all chunks and the end mark in ONE write, since only a
  reset while reading is accepted and a failed write stays a failure").
- skeptic-design-3.md #2, second argument: "Also name in 5.4 the comments that become false: the class comment ... and the one on `closable` ..., and that the case moves into `closable`, so it no longer runs in the strict list." — RESOLVED (task 5.4: "joins `closable`, its slow-database case included";
  "the class comment and the one on `closable` say four").

The run's `events.jsonl` has no `escalation.answered` for the owner's three answers; they are recorded in `ticket.md` as relayed. No change request above is settled by them.

### Criterion drift

Unchanged: the same sentences as in rounds 1 to 3. That the rule covers `first` too is added scope from the ticket; D1's ground holds for it, since no row is left out that is stored today.

### Verdict: CONFIRM

### Non-blocking notes

- `texts.md` is headed "approved by the owner", but two things differ from what was shown to them: text 6 said "Until one of them has a value" and now says "each of them", and text 4 takes the new ending. The edit-form sentence is also left out since. All follow from the owner's rule and no new wording is invented.
  The driver should still mention them, so that the approval covers the final state.
- `proposal.md` does not mention the test-only change of task 5.4 under "Impact". `ticket.md` and `tasks.md` do. One line would complete it.
- Task 5.4: remove the case from the strict list when it moves, and check in the run that the `closable` block has four cases in each of its two groups.
- When 5.1 is done, mark task 3.6 as replaced. Say in `changed-files.md` that mutations 10 to 13 belong to the state before the scope note, where they mutate towards what is now the rule.
- The roll-out risk says an older instance "replaces as today while it serves"; with `first` it also leaves rows out. The flag is off.
- Task 4.2: the page needs one more look with the final texts for "Keep the first row" and the changed edit form. The evaluator's look was before them.
- `measurements.md` was taken with `last`. For `first` the unseen path is the same code, so a new measurement is not needed.
