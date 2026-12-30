# HEL-2276: rule, test, file

A test is named by the start of its title. Short file names: `…Spec` is backend; the others are frontend tests
(`fanout.x` = `pipelineRunFanout.x.test.ts`). **F** = seen red with the rule broken (`red-run/`).

## Server: stream (D1 to D5)

| Rule | Test | File |
| --- | --- | --- |
| Ids: 1 to 100, distinct, the id shape, only `pipelineIds`, JSON; 16 KiB; CSRF | refuse a malformed body with 400, an oversized one with 413 | `SharedRunApiSpec` |
| Unknown and forbidden ids are silently absent | leave out an unknown pipeline and another user's alike | `SharedRunApiSpec` |
| Failed opening: generic 500, place and subscribers given back **F** | give its place back and leave nothing registered | `DashboardRunEventsOpeningSpec` |
| `:` at once, then after every silent heartbeat **F** | send a comment whenever it has been silent | `DashboardRunEventsOpeningSpec` |
| Frames and the request the page sends and reads | read the page's request; write the frames the page reads | `SharedRunSeamSpec` |
| Finished runs only, no error text, stream stays open | carry every finished run without error text | `DashboardRunEventsAccessSpec` |
| Lasting subscriber keeps across runs, terminal events only | keep a shared subscription across finished runs | `PipelineRunRegistrySpec` |
| No subscriber lost while a terminal event is delivered; single ones removed | not lose a subscriber that arrives | `PipelineRunRegistrySpec` |
| Remove one, then all; no empty entry left | take a pipeline out of a shared subscription | `PipelineRunRegistrySpec` |
| 256 unread events fail the stream **F** | fail a shared subscription whose reader falls more than 256 | `PipelineRunRegistrySpec` |
| Another instance's run arrives | a run finished on instance A reaches a shared subscription | `PipelineRunCrossInstanceSpec` |
| Register before reading **F** | deliver a run that finishes while the latest runs are being read | `DashboardRunEventsOrderSpec` |
| Newest succeeded and newest finished, by `completed_at` **F** | start with the newest succeeded and newest finished run | `SharedRunApiSpec` |
| Access predicate equals `findByIdShared` | agree with findByIdShared | `DashboardRunEventsAccessSpec` |
| No new check within 5 s of the last **F** | …not ask again within 5 seconds | `DashboardRunEventsAccessSpec` |
| Removed share leaves; sign-out, expiry, revoked token, failed check end it | stop sending…; send nothing and end…; end once…; end without sending | `DashboardRunEventsAccessSpec` |
| Periodic check closes an idle stream; token's last use not written; tier plays no part | end an idle stream…; …having never written its last use; keep sending after the tier changes | `DashboardRunEventsAccessSpec` |
| `reopen`, then the end, nothing left registered | ask the page to reopen and then end itself | `DashboardRunEventsAccessSpec` |
| 20 per account (session and token), `Retry-After: 30` **F** | be refused with 429 past 20 per account | `DashboardRunEventsAccessSpec` |
| The real defaults: access at most 5 s old, check 12 s, comment 15 s, reopen 240 s, end 270 s, 20 streams, wired by the route group **F** | hold access to at most 5 s old; allow 20 streams; run the streams and the joint reads with those defaults | `SharedRunDefaultsSpec` |
| An answer never read gives the place back | give the place back when the answer is never read | `DashboardRunEventsAccessSpec` |

## Server: joint read (D6, D7, D13)

| Rule | Test | File |
| --- | --- | --- |
| Each kind answers as its single route (200, 400, 404) | answer every kind of read byte for byte | `SharedRunApiSpec` |
| Malformed read, 0 or 101 reads, limit over 200: 400; 256 KiB: 413 | refuse a malformed read with a 400 | `SharedRunApiSpec` |
| Access decided per request | decide access for every request anew | `SharedRunApiSpec` |
| 414 for a URI too long, not run **F** | be refused as its single request would be when its sort or filter is too long | `JointReadLimitsSpec` |
| A failing read is a generic 500 line **F** | answer a generic 500 line when it fails | `JointReadLimitsSpec` |
| 20 s then 503, place kept until the work ends | answer 503 for a read that takes too long | `JointReadLimitsSpec` |
| Closed or never-read answer gives everything back | start no further read…; give the request's place back | `JointReadLimitsSpec` |
| 2 requests, 3 reads at once | be 2 requests per account; run 3 reads at a time | `JointReadLimitsSpec` |
| 1,200 a minute, burst 200, refused whole, nothing charged, one budget per account | refuse a request as a whole; be one budget | `JointReadLimitsSpec` |
| One count of the general limit | count once against the general limit | `SharedRunApiSpec` |
| Price: 1 + rows / 10,000 for a sorted or filtered rows read; others 1, unweighed | count a sorted or filtered rows read once more; count every other read | `JointReadPriceSpec` |
| Inaccessible or unknown Output costs 1, size not read **F** | count an Output the caller cannot access | `JointReadPriceSpec` |
| Dear request passes a full bucket and is paid back | pass a full bucket however dear | `JointReadLimitsSpec` |
| Failed weighing gives the place back, charges nothing | give its place back and charge nothing | `JointReadLimitsSpec` |
| A refused request reads no rows; large reads cost more over HTTP | cost more for sorted reads of a large table | `JointReadPriceApiSpec` |
| Run and backfill raise the version | be raised by a run, and by the backfill | `JointReadPriceApiSpec` |
| Raised with the rows, rolled back with them (root) | give them a new version every time | `NodeSnapshotVersionsSpec` |
| Step branch of `raise`, mark and size **F** | the three "rows saved on a step" tests | `NodeSnapshotStepVersionsSpec` |
| Remembered until written; in place; other instance; write during the count | be worked out once…; be fresh…; see a write…; not keep an answer past | `NodeSnapshotVersionsSpec` |
| Rows without a version; previous release; last Output deleted | be remembered for rows…; be worked out again…; not survive | `NodeSnapshotVersionsSpec` |
| One count for reads together; a failed count not kept; oldest out past the bound | be counted once…; not keep a count that failed; keep at most its bound | `NodeSnapshotVersionsSpec` |
| A call naming no node never remembers **F** | not be remembered at all | `NodeSnapshotVersionsSpec` |
| Size is the highest `row_index` plus 1 | be its highest row index plus one | `NodeSnapshotVersionsSpec` |
| Version row goes with its pipeline **F** | lose its version row with its pipeline | `NodeSnapshotVersionsSpec` |
| RLS forced with four policies; non-superuser migration and grant | allowlist completeness; the migration spec | `RlsPolicyGuardSpec`, `FlywayNonSuperuserMigrationSpec` |
| As the app role: the owner sees the version row, a stranger sees and writes none **F** | be visible to the pipeline's owner | `JointReadPriceApiSpec` |
| The real defaults: 2 requests, 3 reads, 1,200 a minute with room for 200, 20 s, 200 rows, 10,000 rows per extra read **F** | allow 2 requests and 3 reads; allow 1,200 reads a minute | `SharedRunDefaultsSpec` |
| Never more than the burst of 200, however long the rest **F** | hold no more than its burst after a long rest | `JointReadBoundsSpec` |
| The body limit holds for a body that names no length **F** | be refused past its limit also when it names no length | `JointReadBoundsSpec` |

## Page: stream and announcements (D8, D9)

| Rule | Test | File |
| --- | --- | --- |
| One stream for all, 100 ids each | carries every watched pipeline on one stream | `fanout.test` |
| Settles 150 ms, at most 500; new before old closes; a swap keeps it | waits 150 ms; closes the old stream only once; keeps the stream over | `fanout.test` |
| Empty set closes; backoff, jitter, 40 s silence, `reopen` | aborts the connection; retries once; adds up to 20 %; opens again after 40 s | `fanout.test` |
| Session reset closes both streams and watches again **F** | closes the old stream and the one…; asks for a stream again | `fanout.test` |
| A character split over chunks **F** | joins a character split over two chunks | `readLines.test` |
| First sight by age | a run that %s; does not depend on how long | `fanout.snapshot` |
| A success behind a failed or dry run; snapshot order **F** | a success followed by…; leaves the newest run | `fanout.snapshot` |
| A success waits 2 s for its event | event within the wait; no event; event after the wait | `fanout.compare` |
| 404/405 or 3 failures: `runs/latest`, 1/s, each 30 s; 429 is no failure | reads latest runs at once; falls back only after 3; waits as long as | `fanout.fallback` |
| A 200 that is not an event stream is a failure **F** | counts as a failure | `fanout.fallback` |
| Accepted at the whole first message; never answered, held back, trickled or half delivered is a failure, then the fallback; back at a whole message **F** | asks again when a stream is never answered; is not satisfied by single bytes; is not satisfied by the first part; the rest of the held tests | `fanout.held` |
| A slow but complete 100-pipeline snapshot is accepted, and kept while quiet | accepts a 100-pipeline snapshot that takes 24 s | `fanout.held` |
| The fallback's late first look counts an unknown run as news **F** | tells of a run that ended before the fallback's first read | `fanout.held` |
| Leave and return in one go loses nothing | keeps a run…; a run that ends while nobody watches | `fanout.swap` |
| Remembered ids bounded, newest success kept | keeps only the newest few; keeps the newest success | `pipelineRunMemory.test` |
| Gate: 2 s, joint reads or 10 s, all invalidated first, told on return | the five "joined announcements" tests | `fanout.snapshot` |
| A run queues the refresh in every card shell **F** | %s queues the refresh a finished run asks for | `runRefreshWiring.test.tsx` |
| API origin | fetches runs/latest and run-events; posts the joint read | `fanout.origin`, `runReadBatch.origin` |

## Page: joint reads, refusals, metadata (D10 to D12)

| Rule | Test | File |
| --- | --- | --- |
| Window 500 ms; quiet 50, at most 200; 100 each; equal once | sends a single request outside…; sends after 50 ms; splits; sends equal reads once | `runReadBatch.test` |
| A person's read never joins; non-2xx, missing line, 5xx, 401, 404/405 | never joins…; fails a non-2xx line…; on 401; on an older server | `runReadBatch.test` |
| Another 4xx: singly, and the next joins again **F** | sends the reads singly when the request itself is refused | `runReadBatch.test` |
| 429: wait `Retry-After` (+20 % jitter, 1 s if unnamed), once **F** | is sent again…; adds up to 20 % of jitter | `runReadBatch.test` |
| One waiting batch; two refused batches with one read **F** | stays the one waiting batch; answers both askers | `runReadBatch.test` |
| Cancelled when unwatched or signed out | ends when its pipeline…; is forgotten at sign-out | `runReadBatch.test` |
| A mount read never waits, all kinds; mixed with a re-read **F** | goes singly…; is sent singly at once…; splits one read | `runReadBatch.mountRead` |
| Shared caches and the insight card under refusal | metadata and history…; an insight re-read | `fanout.mountRead` |
| Words after 3 s, gone when nothing waits, shown with no refresh time | says updates are delayed; the words go…; the desktop meta row shows it | `UpdatesDelayedNotice*`, `runReadBatch.notice` |
| Rows kept, card not announced as updated while delayed | keeps its rows with no error while the cap is reached | `PanelCard.runRefresh` |
| Only dashboard cards and meta row join, each reader **F** | the metadata re-read…; a story's roles; a card's history; (a) the mount read wins | `dashboardReads`, `useDashboardMeta` |
| Desktop and phone join on opening; 30 s return reads nothing | %s: joins the metadata reads | `PanelGrid.openingJoin` |
| Other pages never join or share a joined read; cancelled not remembered | leaves…alone; gives a page…its own request; asks again after a cancelled read | `fanout.otherReaders`, `usePipelineOwnership.cancelled` |
| Opening: 10 ms, lone singly, rows never, whole failure singly, own dashboard only | the `openingReads` tests; joins on the user's own | `openingReads.test`, `panelThunks.openingReads` |
| Not-owned and public pages send neither request | a panel on a dashboard the caller does not own | `PanelCard.notOwnedNoRunRequests` |
| History's delayed retry keeps its window | retries in a joint-read window | `outputHistoryCache.test` |
| Carried 60 s; never revives an edit; re-read at 60 s or by the timer | keeps metadata…; never makes usable…; reads it again…; is read again | `outputMetaCache.afterRun` |
| Changed columns re-read, sparse ones not; mounted card takes the schema | re-reads…for a column; does not re-read at every run | `PanelCard.runRefresh` |
| New schema keeps the refresh number and config **F** | hands a card a changed schema | `outputMetaCache.afterRun` |
| Request bodies and lines match the server's | asks for…with the body the server accepts | `runSharing.seam` |
| Both requests carry the session cookie to the API's own origin **F** | both requests send the session cookie | `runSharing.rules.test` |
| Both requests carry the CSRF header **F** | both requests send the session cookie… and the CSRF header | `runSharing.rules.test` |
| Leaving one pipeline does not end the other reads of its request **F** | cancelling one pipeline's read leaves the others | `runSharing.rules.test` |
| "Updates delayed" after 3 s in total, though each refusal is short **F** | says updates are delayed after 3 s in total | `runSharing.rules.test` |
| The words stay while the other cause lasts **F** | keeps saying so while the stream is refused | `runSharing.rules.test` |
| The words go when a refused stream's pipelines are left **F** | stops saying so when the pipelines of a refused stream are left | `runSharing.rules.test` |
| The 60 s re-reads and the changed-columns re-read are joined **F** | the metadata re-reads at 60 s and after changed columns | `runSharing.rules.test` |
| Changed columns are read again when the first re-read failed **F** | asks for changed columns again | `runSharing.rules.test` |

## No test, and why

This list and the tables come from a sweep of D1 to D13. They are no proof of completeness.

- **5,000 remembered answers**: a memory bound, no promise hangs on the number; the dropping is tested with a small one.
- **The token and hashes are never logged**: a negative over all log output; the code logs the exception class only.
- **`recheck` with neither cookie nor token answers false**: unreachable behind `authenticate`.
- **A request body that stalls (408)**: would need a real 10 s wait; shared with the other body readers.
- **`raise` from a write naming no node**: no production caller makes such a write.
- **The gate's "a batch waits" line**: the other two conditions keep the gate shut on their own.
- **"· " separator and the words' place on the phone line (CSS)**: jsdom applies no layout; looked at in the browser.
- **A repeated batch that never gets any answer** (skeptic-final-2, note): runs already waiting are told only at the next
  run, not after 10 s. No test, and not changed here: a dead connection only.
