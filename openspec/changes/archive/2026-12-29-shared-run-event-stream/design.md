## Context

`pipelineRunFanout.ts` holds one `GET /api/pipelines/:id/run-events` per pipeline. `PipelineRunRegistry` ends each one at a terminal
event; the client reopens it 500 ms later and compares with `GET .../runs/latest`. Access is checked only at opening, so again after
each run. A finished run then costs, per panel, rows and Output metadata (plus history for metric/chart, insight for insight panels),
and per pipeline a summary, a stream and a latest run. Facts used below: the DB pool has 5 connections per instance; Pekko's
`request-timeout` is 20 s until the response starts, `idle-timeout` 300 s; Cloud Run's request timeout is 300 s by default, is
inherited by later revisions, and is set in no file of ours, so production's value is unknown; `ApiRoutesTree.scala` has 396 lines.

## Goals / Non-Goals

**Goals:** 20 pipelines over HTTP/1.1; under 120 requests a minute for 1, 3 and 10 pipelines every 5 s; a source change on screen within
10 s then (HEL-2258's promise); access no weaker than today's; HEL-2273's gaps not worse; old page with new server and the reverse work.
**Non-Goals:** see the proposal.

## Decisions

### Stream

**D1: route.** `POST /api/run-events`, body `{"pipelineIds":[...]}`: 1 to 100 distinct ids of `[A-Za-z0-9-]{1,64}`, at most 16 KiB, else
400/413. A POST because 100 ids do not fit the default URI limit. It sits inside `authenticate`: CSRF header, scoped-token confinement and
the general limiter (1 request) apply. A valid request is answered 200 `text/event-stream`; an unknown and a forbidden id are both
silently absent, also when all are. Frames: `:` at once and after 15 s of silence; `event: latest-runs`, `data:
{"pipelines":[{"pipelineId","runs":[{"runId","status","ageMs"}]}]}`, once, one entry per accessible pipeline (no runs if none has finished);
`event: run-status`, `data: {"pipelineId","runId","status"}` for terminal statuses only (no `errorLog`: the page doesn't use it);
`event: reopen`, `data: {}`. An internal failure before the response starts is a generic 500 (HEL-299).

**D2: registry.** `subscribeMany(ids)` returns the source and a handle with `remove(id)`. The one `refs` map stays the only record of
subscribers, keyed by pipeline (HEL-2258 reads it); an entry now also says whether it is *lasting*. A terminal broadcast completes and removes
only single-pipeline entries; lasting ones stay, and get terminal events only (progress never enters their buffer). Adding happens inside
`refs.compute`, and a broadcast takes the single entries out before telling them, so no subscriber lands in a discarded set (HEL-2273 G4).
An empty set leaves the map. Lasting buffer: 256 events; overflow FAILS the stream, so the page reopens and catches up instead of losing one.

**D3: order.** Batch access check, register the accessible ids, read the latest finished runs, send them, then the buffered events. A run is
thus in the snapshot, on the stream, or both; the page drops duplicates by run id. Per pipeline the snapshot names up to two runs, both chosen by
`completed_at`: the newest SUCCEEDED one and the newest finished one (often the same). One alone would hide a success behind a later failed or dry
run, and `started_at` would hide the later-ending of two overlapping runs. Postgres picks them, not Scala over all retained runs. `ageMs` is server now
minus `completed_at`.

**D4: access while open.** One check = the credential still resolves to the same user, and `accessibleIds(ids, user)`: one query with the
predicate of `findByIdShared` (owner, or a named grant), beside it in `PipelineLookupOps`, and a test that the two agree for owner, editor,
viewer, stranger and unknown. It runs before a terminal event is sent unless the last check was made at most 5 s ago, and every 12 s (so "within 15 s" holds with the query included; the heartbeat stays 15 s). A lost
pipeline leaves the registry silently; a lost credential ends the stream; a check that FAILS (database error) ends it too and sends nothing. So after
access or session is gone, no event is sent more than 5 s later, and within 15 s it is unregistered or closed. A pipeline shared later is
picked up at the next reopen. `AuthDirectives` offers the credential re-check as a function; the token is never logged and a PAT's last-used is not
written. The tier plays no part in who may see a run.

**D5: lifetime.** At 240 s the server sends `reopen`, at 270 s it ends the stream. The page opens the next stream first and closes the old one when the
next is accepted. If Cloud Run cuts earlier, that is a dropped stream: the page reopens and catches up. At most 20 of these streams per account and
instance; the next is 429, `Retry-After: 30`. The place is given back when the stream ends or was never started (as `DraftPreviewRoutes` does).

### Joint read

**D6: route.** `POST /api/run-reads`, body `{"reads":[...]}`, 1 to 100, at most 256 KiB. A read is `{"kind":"rows","outputId","offset","limit",
"sort"?,"filter"?}` (limit at most 200, what the page asks for), `{"kind":"output"|"history"|"insight","outputId"}` or `{"kind":"pipeline",
"pipelineId"}`. `sort` and `filter` are the strings the single route takes. A malformed read is a 400 for the whole request. The answer is
NDJSON, one line per read as it completes: `{"index","status","body"}`.
- **Same answer as the single route, by construction:** each read becomes the matching `GET`, run through this user's real `OutputRoutes` and
  `PipelineRoutes` sealed with the same top-level handlers. Access checks, sort and filter checks and 404 bodies cannot drift. Only these five
  shapes exist; the caller never supplies a path. Rejected: calling the services again (a second copy of the mapping).
- A read that takes 20 s gets `{"status":503}`, as today's timeout; its place among the 3 (D7) is given back when the work itself
  ends, so slow reads never pile up past 3. The server holds at most 3 finished bodies per account.
- Closing the connection stops the reads that have not started and gives the place back, also when the answer was never started.

**D7: limits (the back door).** Each joint request costs 1 of the 120. In addition, per ACCOUNT (the resolved user id, for a session and for every access
token of that user alike) and instance: 2 joint requests at a time (429, `Retry-After: 1`); 3 reads at a time over both, so one account
never holds a whole pool of 5; and the owner's cap of **1,200 reads a minute** as a token bucket (20 a second, room for 200), charged as a whole or
refused as a whole (429 with the seconds until it fits; a refusal charges nothing). A bucket and not a fixed window, which would freeze a second
tab for up to a minute. The 20 streams of D5 use the same key. The numbers are constructor values, not settings.

| one account, one minute, one instance | before | after |
|---|---|---|
| requests | 120 | 120 |
| reads | 120 | 120 single + 1,200 joint (1,400 in the worst minute); large sorted or filtered ones fewer (D13) |
| rows | 60,000 | + 280,000 at most |
| reads at once | the browser's limit | + 3 |
| open streams | no cap, one per pipeline | new route: 20; the old route is unchanged |

**D13: large reads count more, and one repeated check is remembered** (owner, 2026-12-29, after measuring: 1,200 sorted and filtered reads of 50,000 rows took 116 to
125 % of a processor). One small table, V178: `node_snapshot_versions(pipeline_id, node_step_id, root_id, version uuid)`, one row per saved
table, unique per node like `node_snapshots` (two partial indexes), foreign key to `pipelines` with cascade, RLS enabled and forced with the four policies of `node_snapshots`.
- *Raised by the write:* `NodeSnapshotVersions.raise(pipelineId, nodeStepId, rootId): DBIO[Unit]`, an upsert with a fresh `gen_random_uuid()`, runs in the lowest write
  action (`overwriteRowsActionRendering`), in the rows' transaction, right after the guard, so two writers of one node queue there. Runs and backfills both pass it. HEL-2258 will soon update
  only changed rows and keep row ids: it keeps this one call. A uuid and not a counter: a version row made again must never repeat an old value. Rows of deleted steps stay until the pipeline goes: harmless.
- *Price:* a `rows` read with a sort or a filter costs 1 + `size / 10,000` (rounded down); every other read costs 1. The size is the node's highest `row_index` plus 1 (every writer numbers from 0 without gaps): one backward
  index step, 0.018 ms against 8 ms for a count, and always the real one, also for rows saved before V178. One query weighs a whole request, each node once, after the place among the 2 joint requests is
  taken (given back on a refusal, and when weighing fails). Only Outputs on pipelines the caller can access (`accessibleIds`) are weighed; any other id costs 1, so a price never tells the size of something they can't see.
- *A request dearer than the bucket's room* (100 reads of 50,000 rows cost 600) must not wait forever: a request passes when the bucket holds its price or is full, and the price is taken in full, below
  zero if need be. The next one waits until that is paid back. `Retry-After` follows from it. The long-run rate stays 1,200 a minute.
- *Remembered check:* `distinctValueCountCapped` (may this column be filtered?) goes through all rows on every filtered read. Its answer is kept in memory per node, column and cap together with a MARK: the pair
  (version or none, `id` of the row with `row_index` 0 or none), read in one statement BEFORE counting. Same mark: no scan. Another: count. The pair, because one half alone misses a case: a full rewrite without `raise` (the previous release
  during a rollout) and a delete (V174's trigger, a removed root) change the first row's id; an in-place change keeps that id but raises the version. A write during the count leaves an answer under the old mark, dropped at the next read. Reads
  at the same moment share one count (the pending one is kept, and dropped if it fails). At most 5,000 answers, oldest out first. Every instance reads the mark from the database, so a write on another one counts
  too. A call that names neither step nor root never remembers. Single reads get cheaper as well; what is allowed does not change.

**For HEL-2258 (runs that update only changed rows): what to keep.**
1. Every transaction that writes `node_snapshots` rows calls `NodeSnapshotVersions.raise(pipelineId, nodeStepId, rootId)` once, right after the guard. It is in `overwriteRowsActionRendering`; if that function is replaced or
   bypassed, the call moves along. Without it an in-place change keeps the first row's id, and a remembered filter check stays wrong.
2. A write that changes nothing may skip the call.
3. `row_index` stays gapless from 0: the price of a read is the highest one plus 1. Surplus rows are cut at the end.
4. Tests that go red when a write forgets the call: "give them a new version every time, and roll it back with them" (`NodeSnapshotVersionsSpec`) and "be raised by a run, and by the backfill of an Output added later" (`JointReadPriceApiSpec`).
   "be fresh when one saved row changes in place" (`NodeSnapshotVersionsSpec`) does NOT notice it: it changes the row by SQL and calls `raise` itself. Add one that changes a single row through your new write and expects a fresh filter answer.
   Those two cover rows on a ROOT. `raise`, the mark and the size have a second SQL branch for rows on a STEP, covered by `NodeSnapshotStepVersionsSpec`: "get a new version with every write, and a fresh filter check after a rewrite",
   "have a fresh filter check when one row changes in place with a new version" and "be weighed by their own number". Keep both node kinds covered.
5. The registry: subscribers stay keyed by pipeline, all adds and removes are in `PipelineRunSubscribers.scala`; `watchedPipelineIds` and the first-subscriber listener belong there. A lost pipeline leaves within 15 s. V179 is yours.
   The stream registers its subscriber BEFORE it reads the latest runs, so a run that ends during the read is not lost; `DashboardRunEventsOrderSpec` goes red if that order is turned round.
6. **Check your 10-second promise yourself.** In one run of the final review with 10 pipelines every 5 s, the server finished each pipeline's runs 10 to 15 s apart instead of 5 (changes on screen: median 9.5 s, slowest 14.1 s). The cause is unknown; three
   other runs (one of the review, two of 90 s here) were normal: 5.2 s apart. From a finished run to the card this change added 2.5 s at most in 1,089 updates (`measurements.md`; probe: `.concertino/scratch/HEL-2276/probes/delay-probe.mjs` in the main checkout).

### Page

**D8: one stream per page.** `pipelineRunFanout.ts` keeps its public functions and one entry per pipeline; a new `runEventStream.ts` owns the
connection. When the watched set changes it waits until 150 ms pass without a change (at most 500 ms), opens a stream for the new set, and closes
the old one once the new one is accepted; an empty set closes it. One stream per 100 pipelines. A refused or dropped stream retries with today's
backoff; 40 s without a byte counts as dropped. A stream is accepted only when its whole first message (`latest-runs`, which the server sends at once) is here, not at its headers or a byte. The opening has its own limit of 25 s (above the server's 20 s) for the headers and again from the headers to that message, which single bytes and comments do not restart, so a stream that a proxy swallows, holds back, trickles or passes on in blocks counts as a failure and leads to the fallback below.
- *A snapshot run* goes through the existing rules of `pipelineRunRecord.ts` instead of `runs/latest`. On a pipeline the page already knows, a run is NEW if the page has
  neither adopted nor announced it (it now remembers adopted ids too), whatever else it knows: a later failed or dry run learned from the fallback, from another
  instance, or because storing rows overlapped it must not hide a success. New: announce (a succeeded one at its event, or after 2 s). Not new: adopt. Cost: at most one
  extra refresh after a reload or a fallback, where only one id was known. **First sight of a pipeline:** a run whose `ageMs` is smaller than the time since the page began to watch it plus 3 s is new, else it is adopted
  silently. This replaces the read before the stream, needs no clock agreement, and does not depend on how long opening takes. The 3 s make up for the
  settling wait and for `completed_at` being taken when the run STARTS storing rows, so G2 does not grow unless storing takes over 3 s; the cost is at most
  one more refresh when a page opens just after a run.
- *Old server or no stream:* on 404/405, or after 3 failures in a row, the page also reads `runs/latest`, one pipeline a second in turn, each at
  most every 30 s, until a stream is accepted: at most 60 requests a minute. A 429 is not a failure: the page waits `Retry-After` and shows the
  words of D11. Waits get up to 20 % of jitter, so pages don't all return at once after a deploy. That first read may come long after the
  cards' own, so an unknown run it finds more than 3 s after watching began counts as news.

**D9: joined announcements.** A run to be announced waits in its entry (the newest succeeded one, and whether any ended). A page-wide gate
announces all that waits: at once if the last refresh started 2 s or more ago and its joint reads have settled (or have been under way for 10 s), else as
soon as that holds. While a batch waits after a 429 the gate stays shut, however long. It first invalidates EVERY waiting pipeline and only then tells any
listener: `outputMetaCache` drops a read that an invalidation of any pipeline overtakes. Joining the ANNOUNCEMENT, not the requests, means no card is
told while its own run refresh is loading, where it would drop it (G3 not worse); for the 10 s case the run path calls `queueRefresh`, not `refresh`. A run counts as told only when announced, so a user who leaves
meanwhile is told on return; `closeEntry` and the session reset drop what waits.

**D10: joining the reads.** `runReadBatch.ts` offers `runReadGet(read, single)`. For 500 ms after an announcement the read functions join a
batch, sent when 50 ms pass without a new read (at most 200 ms); otherwise they send their single request as today. The panel hooks keep their logic:
the thunk passes that panel's own offset, sort, filter and cross-filter. A rows read that a person starts (new sort, filter or
control) never joins, so it can't be held back by a refused batch ("Load more" is disabled while a refresh is under way, as today): only the refresh path of `usePanelData` marks its read as joinable. Equal reads are sent once. A non-2xx line rejects with an `AxiosError`
carrying status and body (callers branch on 400 and 404). 404/405 (old server): the reads go singly, and so does everything for 60 s. 401: one read
goes singly, so the usual sign-out runs. A line that never came, or a network error: those reads fail as a failed single read does. History's
delayed retry (`HISTORY_RETRY_DELAY_MS`, after a failed run) opens a window of its own. **Joining is asked for by name**: only the dashboard's cards and meta row ask; every other page's read is its own request, and is never handed a card's joined read still in flight (leaving the dashboard cancels those). Panels read through someone else's dashboard, and public pages, never join. **Opening a dashboard** (added after measuring: 10 pipelines with 30 panels cost
111 requests to open, so the first refresh met the limit of 120): the Output metadata, summary and history reads its cards make while mounting join too, sent after 10 ms of quiet; a lone one goes singly; rows never join here, so the first picture isn't held up. If this request fails as a whole (429, 5xx, network, old server), its reads go singly at once, so every card ends as it would have with its own request; D11's waiting is for refreshes only.

**D11: a refused refresh.** On 429 (the cap, the 2 at a time, or the general limit) the batch waits `Retry-After` and is sent again: no error, no lost
update. The page has at most one batch waiting (D9 keeps the gate shut; new runs collect in their entries, and an equal re-read joins the waiting one). Only a re-read after a run waits: a read made because something mounted goes on its own, so nothing that has just appeared is left empty. The cards keep their
rows and their refreshing state. After 3 s of waiting in total, the dashboard meta row (desktop) and the phone caption say "Updates delayed" beside the refresh
time, as a polite status, until a batch succeeds (or, when a refused STREAM caused them, until one is accepted).
- *Its life:* a read belongs to its pipeline's entry. When a pipeline has not been watched for the settling wait of D8 (a phone/desktop swap unsubscribes and
  subscribes in one go), its reads are taken out and rejected as cancelled; an empty batch ends. A session reset aborts the request, rejects everything
  and clears the timers, so nothing of one user is ever sent with the next user's cookie. `runReadBatch.ts` declares its session-reset coverage.

**D12: only reads a run can change.** The summary does change (last run time and status, shown in the meta row). Output metadata: a run can change only `schema`,
and the re-read exists so a returning card can reuse its rows (HEL-1575); mounted cards don't take it. So metadata that was VALID immediately before the
run's own invalidation, and was read less than 60 s ago, is carried over that invalidation without a request. Metadata that an edit had made invalid is
never revived: it is re-read as today. What has reached 60 s is re-read with the next refresh; if none comes within 5 s, one page-wide timer opens a window
(D10), so these re-reads are joint too. **Changed columns:** when a page-0 answer names a column the held schema lacks, or a different set of columns than that panel's previous
page-0 answer, the metadata is re-read at once whatever its age, and mounted cards take the new `schema` (only that: their config is not touched). A single run costs what it costs today; a 5 s pipeline costs 1 a minute per Output, not 12. 10 pipelines every
5 s with 3 panels then cost 480 (tables) to 840 (charts) reads a minute, plus 30: under the cap with room.

## Measurements to record

Done and recorded in `measurements.md`: requests, refusals and freshness with 1, 3, 10 and 20 pipelines; load at 120 single and 1,200 joint reads in the cases (a) chart
panels and (b) sorted and filtered reads of 50,000 rows. Still to do: both load cases again with D13 as built, warm backend; clearly above 25 % of one processor: tell the driver before going on.

## Risks / Trade-offs

- **Up to 2 s later** when another run finished less than 2 s before; a lone pipeline is not delayed. Checked against the 10 s line.
- **One slow read holds back the next refresh** (at most 10 s), not the other cards of this one: each line is applied on arrival.
- **A missed cross-instance notice** (lost LISTEN connection) is found at the next reopen, within about 4.5 minutes; as today for a quiet stream.
- **Hidden tabs** keep their stream and reads, as today. Tabs share the account's 120 and 1,200.
- **A dashboard that sorts or filters very large tables** updates less often at the cap; it says "Updates delayed" (owner's choice). A batch dearer than 200 needs a FULL bucket, so another busy tab can hold it back longer.
- **Two overlapping streams** deliver an event twice; the run id drops the second.
- Existing tests that count or mock per-pipeline streams describe the old shape. Each change is listed with its reason; the RULES they check (once
  per run, silent first load, late event, return) are kept.

## Planner Notes

Self-approved: names, the numbers in D1, D4, D5 and D8 to D12, NDJSON (as draft-preview), a small token bucket beside `RateLimiter`. Owner: the 1,200 and D13's two parts.
Self-approved in D13: names, the uuid, the foreign key, the price in debt, the 5,000.
Files that would pass about 400 lines are split; both routes mount through one new route group in `ApiRoutesTree.scala`.
