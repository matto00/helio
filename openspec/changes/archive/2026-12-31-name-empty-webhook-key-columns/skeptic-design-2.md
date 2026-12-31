## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed on `af938f13137316de97321c4841cffbea70cabbbb` plus the untracked change folder. Read only: no test, probe or server was run. Every conclusion about behaviour is from reading the code.
`prior-reports.sh` answered `READY count=1`; I read skeptic-design-1.md in full. `openspec validate name-empty-webhook-key-columns --strict` answers "is valid".

### What I verified (with evidence)

**Deletion**
- D3 removes nothing that is kept today. The only new path is a decision with an empty `removed` and every incoming index kept. `takeOut` with no `removed` writes nothing, and `keptOf` leaves text and hashes whole when
  `incoming.size == rowCount` (`DataSourceRowAppendOps.scala`). When every column is in `seen`, today's `RowKeyDecision` runs unchanged.
- Any fault in the kept list falls on the safe side: a missing field, a missing name or an old state decodes to an empty set, so rows are added.
- The first value ends the protection. A later row that is empty in the column and equal in the rest then replaces every piled-up row that matches, unrelated ones included. D3 ("At the first value") and Risks say this.
  It is the ticket's "replaced as today" for a sometimes-empty column.

**Lock and transaction**
- `storeWebhookDelivery` runs `lockSource`, the credential claim, `planOf`, then `append`, in one transaction. A state read after the lock sees the first writer's commit, on one or two instances.
- `sameParseAs` compares the row key, so names gathered for other columns answer `Changed`. Leaving `seen` out of `WebhookPlan` is safe, because it is read again under the lock and does not affect parsing.
- `addCounts` does not write `shape` on conflict, so counting a repeat cannot erase the list. A refused append rolls back, so its names are not kept.

**Settings write**
- `writeWebhookSettings` checks the marker under the lock, writes a priced `shape` first and `writeHashes` after it. The names therefore survive a switch to `incremental` that comes with a key. A state row always exists by then
  (`emptyState` or the priced insert).
- A `keep`-only change answers `KeyHashWrite.Keep`, so the list stays.
- `first` leaving out a whole delivery and writing nothing is right: an equal hash means the stored row is filled in the same columns.

**Page, API, texts, spec**
- `texts.md` rows 1 to 6: each is true in its state under D1 and D3, and they cover every combination of `keep`, one or several columns, and some or all columns empty. "None of the stored rows has a value" follows from "never since the
  columns were set", because setting a key looks at every row the cap has not skipped.
- Treating the key as absent in `repeatText` gives sentences that are true with the skip setting on and off, and drops "Rows without a key are added twice.", which would be redundant.
- The MODIFIED requirements keep the text and scenarios of the current spec, except where the behaviour changes on purpose.
- HEL-2279's worktree calls `AppendPolicy()` and builds `StoredShape` and `IncrementalFacts` without the new field, so defaults keep it compiling. It has also given `appendRows` a fourth parameter, so the merge touches the same signature.

### Stated selection criterion

For the reading of "has had a value" (D1): "A row is never deleted under D1 that is kept today." Against "no stored row has one now": "A sender that stops filling a column would switch replacing off on the day the last filled row is dropped,
up to 10,000 rows later, though the owner sees a column that worked: the ticket's "Must not"." For the place (D2): "no migration".

### Prior change requests

- skeptic-design-1.md #1: "**D4: the API can name a column of the old key after a change of key.** ... Specify that the key columns and `keyColumnsWithValue` (and the row count for "holds rows") are read by ONE statement: the summary statement in
  `DataSourceWebhookOps.webhookTokenStatus` can join `data_sources` for the config. Name this in tasks 1.4 and 3.4 or 3.5." — RESOLVED. D4: "The key's columns, `seen` and the row count come from ONE statement: the summary query of `webhookTokenStatus`,
  which also joins `data_sources` for the config." Also in task 1.4, and in 3.4 ("key changed between the two reads of `status`"). The code allows it: the summary is one `sql` statement under the owner's context.
- skeptic-design-1.md #2: "**D5, task 3.8: the page can warn about a column that is no longer in the key.** ... Specify that the page uses only listed columns that are in the source's present `rowKey.columns` (none when there is no key), in the one pure function that
  both the notice and the two sentences use, with a jest case for a save whose status read fails." — RESOLVED. D5: "One pure function gives the columns to name: those the API lists that are also in the source's present `rowKey.columns`, none without a key."
  Also in tasks 2.2 and 3.8, and in the spec scenario "The name was corrected".
- skeptic-design-1.md #3, first argument: "It now demands "added twice" while the newest row is kept and a column has never had a value, but still demands without exception ... Add the exception to those two sentences." — RESOLVED. The spec delta now has
  "While a key column has never had a value and the newest row is kept, the page SHALL say neither, since nothing is replaced", and D5 says the "older state" and "last to arrive" sentences go too.
- skeptic-design-1.md #3, second argument: "`repeatText` is shown in two places on the page ... Say what the edit form shows when the draft's columns are the saved ones and one has never had a value, and when they differ ... and make the spec match. Cover the
  unchanged draft in task 3.8." — RESOLVED. D5 covers the open edit form in both cases and follows the draft's `keep`. The spec has the same rule, and task 3.8 has "the edit form with the saved columns and with others included".
- skeptic-design-1.md #4: "**AC 1 is narrowed without saying so.** ... State there that AC 1 is read as "has never had", what is therefore not named, and why, and have it go to the driver with the texts" — RESOLVED in the artifact. The acceptance table states the
  reading, the case that is not named, and the reason. It says this was "Sent to the driver with the texts". I could not confirm the sending: the run's `events.jsonl` holds no record of it. See the first note below.

### Criterion drift

Unchanged. Both sentences recorded in round 1 are still the stated grounds of D1, and "no migration" is still the ground of D2. D1 now also says what the rejected reading would protect, which is a refinement.

### Verdict: CONFIRM

### Non-blocking notes

- Before the build is judged against the ticket, the orchestrator should make sure the driver has the narrowed reading of AC 1. Nothing in the event log shows it was sent.
- D4: keep the summary query answering one row when the source is gone. Today it always does, because it starts from an aggregate. An inner join on `data_sources` would make `.head` fail, a 500, if the source is deleted between the two reads. Use a LEFT JOIN.
- D4: whether `dedupe` is sent at all is still decided from the config read earlier. If a key is set between the two reads, the field is missing for that one answer. Harmless; using the joined config there too removes it.
- Text 2: "a value in the key columns "shpo" and "ordr"" can be read as "no row has both". "in the key column "shpo" or "ordr"" cannot. The same goes for rows 4 and 6. For the owner's approval.
- D5 "While there is such a column and the newest row is kept" uses the saved `keep` for the two sentences outside the form, and the draft's `keep` inside it. Task 3.8 should include saved `last` with the draft on `first`, and the reverse.
- Task 1.2: only the list may be put into the decision early. The reset of the paths when nothing is stored (`holds` false in `store`) must stay as it is.
- The merge with HEL-2279 will conflict in `appendRows`: it adds the parameter `takeOutNewest`. Small, but name it to whoever merges second.
