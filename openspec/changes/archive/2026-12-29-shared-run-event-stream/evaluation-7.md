## Evaluation Report — EVAL_CYCLES=3 (evaluation-7.md)

Reviewed commit: 342eae89954eb1cde97440c3ab2371b5382132f3. Judged: the change since c5f095292, i.e. the one change request of evaluation-6. The rest stands as reviewed in evaluations 1 to 6.
E = `/home/matt/Development/helio/.concertino/runs/HEL-2276/evidence/.concertino/scratch/HEL-2276/e6/`.

### Phase 1: Spec Review — PASS
- No product file changed since c5f095292: outside `openspec/` only the two new test files.
- `test-map.md`: every rule below has its row, and the list says it is no proof of completeness. `measurements.md`: the three wordings are right now.
- `design.md`, "For HEL-2258", item 6: true to the records (the review's slow run 9.5 / 14.1 s with runs 10 to 15 s apart; three normal ones; 549 + 540 = 1,089 updates, slowest 2,461 ms). It says plainly that the cause is unknown.

### Phase 2: Code Review — PASS
**The committed tests are the ones I proved.** `JointReadBoundsSpec.scala` is byte for byte the same. `runSharing.rules.test.ts` differs only in Prettier's line breaks and indentation (equal once blanks and
line breaks are taken out). So no break was repeated; the red runs are those of evaluation-6 (`E/new.out`), made against the same product code.

| Break that mattered | Test in the committed files that turns red on it |
| --- | --- |
| 06 joint read sent without `credentials: "include"` | both requests send the session cookie to another origin, and the CSRF header |
| 07 run stream sent without the CSRF header | both requests send the session cookie to another origin, and the CSRF header |
| 08 joint read sent without the CSRF header | both requests send the session cookie to another origin, and the CSRF header |
| 16 leaving one pipeline aborts the whole request | cancelling one pipeline's read leaves the others of the same request under way |
| 34 each refusal starts the 3 s of "Updates delayed" again | says updates are delayed after 3 s in total, though the refresh is refused again every second |
| 21 clearing one cause of the words clears the other too | keeps saying so while the stream is refused, though the reads get through |
| 04 the words stay after a refused stream's pipelines are left | stops saying so when the pipelines of a refused stream are left |
| 31 the timer's 60 s re-reads are not joined | the metadata re-reads at 60 s and after changed columns are made in a window, so they join |
| 32 the changed-columns re-read is not joined | the metadata re-reads at 60 s and after changed columns are made in a window, so they join |
| 24 after a failed re-read, changed columns are never read again | asks for changed columns again at the next refresh when the re-read failed |
| A5 the read budget grows past its burst during a rest | hold no more than its burst after a long rest |
| B3 the body limit looks only at the stated length | be refused past its limit also when it names no length |

The first ten tests are in `frontend/src/services/runSharing.rules.test.ts`, the last two in `backend/src/test/scala/com/helio/api/routes/pipelines/JointReadBoundsSpec.scala`.

Gate records on this commit, read: `rules-jest` 7 of 7, `bounds-spec` 2 of 2 (both by name), lint, typecheck, format, test-rules, scala-quality exit 0. No suite, as asked.

### Phase 3: UI Review — N/A
No product code changed.

### Overall: PASS

### Non-blocking Suggestions
- In `test-map.md` the new rows stand after an empty line, so they are not part of the table above them and show as plain text. Take the two empty lines out when the file is next touched.

### All 51 breaks and their results (at c5f095292)
Patches: `E/patches.tgz`. Page breaks ran one at a time (`E/fe.out`, 890 tests). Server breaks ran in two groups, A and B (`E/be.out`, 483 tests), so there the test is matched to the break by what it checks.
"Green, now tested" = in the table above. "Green, left" = not noticed, with the reason it was left.

| Break | Result then |
| --- | --- |
| 01 old stream closed when the first of several new ones is accepted (over 100 pipelines) | Green, left: the snapshot of the second one names what was missed |
| 02 the fallback reads go on after a stream is accepted | Red: falls back only after 3 failures in a row |
| 03 the count of failures is not reset | Red: falls back only after 3 failures in a row; the bounded backoff test |
| 04 | Green, now tested |
| 05 run stream sent without `credentials: "include"` | Red: opens exactly one fetch for two concurrent subscribers |
| 06, 07, 08 | Green, now tested |
| 09 fallback not stopped when the last pipeline is left | Green, left: the emptied stream stops it 150 ms later |
| 10 a run waiting for its event kept after leaving | Red: leaving within the wait leaves no timer |
| 11 the same at sign-out | Green, left: at most one needless refresh, only for a card still mounted; leaving clears it |
| 12 a failed run invalidates held rows too | Green, left: one needless read at the next mount |
| 13 an event for a run that waits from the record stays "record" | Green, left: at most one refresh more |
| 14 the known run moves back | Red: a newer failed run announced during the wait stays the baseline |
| 15 reads being collected are not cancelled | Red: splits more than 100 reads into requests of 100 |
| 16 | Green, now tested |
| 17 opening reads under way are not cancelled | Red: cancels the reads of a left dashboard |
| 18 over 100 opening reads in one request | Red: puts at most 100 reads in a request |
| 19 an old server is asked again at once on opening | Red: an old server is not asked again for a minute |
| 20 someone else's dashboard keeps the opening window | Red: joins nothing on someone else's dashboard |
| 21 | Green, now tested |
| 22 metadata lost while its 60 s re-read runs | Red: reads it again once it is 60 s old, and shows the old one |
| 23 two changed-columns re-reads of one Output not shared | Green, left: one needless read; both are joined |
| 24 | Green, now tested |
| 25 the first load of a card re-reads the schema | Green, left: one needless read, once per column |
| 26 a restored copy counts as fresh | Red: reads a restored copy again at the next fetch after a run |
| 27 a body the page can't read ends the whole answer | Green, left: only for a `200` whose body breaks the contract the seam tests hold |
| 28 single requests for ever after an old server | Red: on an older server reads singly, and keeps doing so for 60 s |
| 29 the retry after a refused cross-filter goes singly | Green, left: one request more |
| 30 a frame that is not JSON ends the stream | Green, left: the server never writes one; the stream would reopen |
| 31, 32 | Green, now tested |
| 33 another page is handed a card's joined history read | Red: gives a page that did not ask to join its own request |
| 34 | Green, now tested |
| 35 a gate that finds reads only collected does not look again by itself | Green, left: the end of those reads wakes it |
| 36 a mount read is collected while a batch waits | Red: does not join a refused batch from a later window either (4 kinds) |
| A1 the age of an access check counted from its end | Green, left: differs by the time of one query |
| A2 any status counts as finished | Green, left: only the three finished ones ever have an end time |
| A3 the remembered filter check forgets which column | Red: exactly what distinctValueCountCapped returns; grants eq/in for a low-cardinality column (and 2 more) |
| A4 giving a stream's or request's place back twice counts twice | Green, left: no path gives it back twice today |
| A5 | Green, now tested |
| A6 no `Cache-Control: no-store` on the joint read | Green, left: an answer to a POST is not stored |
| A7 giving a read's place back twice counts twice | Red: run 3 reads at a time over both requests |
| B1 the remembered check forgets the cap | Green, left: there is one cap |
| B2 waiting reads served last in, first out | Green, left: order within one account only |
| B3 | Green, now tested |
| B4 a request without a place is weighed too | Green, left: three small queries, bounded by the general limit |
| B5 the re-check accepts any signed-in user | Green, left: a session belongs to one user |
| B6 the stream's subscription stays after its answer ended | Red: give the place back when the answer is never read |
| B7 a grant of another resource type counts | Green, left: ids are random and not shared between types |
| B8 a root's mark looks at the first row of the whole pipeline | Green, left: needs several roots and a write by the previous release |

Red: 18. Green, now tested: 12. Green, left: 21.
