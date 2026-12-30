## Context

`runEventStream.ts` makes a new `Connection` (attempt 0) for every watched set, so the wait of three held openings (25 s each plus backoff,
about 78 s) starts again on every dashboard. `reconcile` (`pipelineRunRecord.ts`) reads `runs/latest`, one run by `started_at`. The stream's first
message already names the newest succeeded and newest finished run (`latestFinishedInternalBatch`, `applySnapshot`). HEL-2276's
table and proxy script: archived `2026-12-29-shared-run-event-stream/measurements.md` and `.concertino/runs/HEL-2276/evidence/probes/matrix.mjs`.

## Goals / Non-Goals

**Goals:** the ticket's "done when" lists. **Non-Goals:** see the proposal.

## Decisions

**D1: the button.** `DashboardRefreshLine` renders `UpdatesDelayedNotice` before `RefreshButton` in one of its three forms only, so React replaces
the button when the text arrives. All three get `key="refresh"`. Proven in CI: in the trace of job 163133082755 (hel1738) `boundingBox` was asked for in
the reserved form and answered null 436 ms later in the filled one. A mouse press that straddles the swap is lost too (a click needs both ends on one element); a touch tap across it was not lost in the probe (`measurements.md`). First commit, alone.

**D2: the rule, in one sentence.** *The stream doesn't get through when three openings in a row, made while the browser was online, each waited at least 10
seconds without one whole first message.* An opening is judged when it ends, by whatever ends it (our 25 s limits, the proxy, or the user moving on to another dashboard):
- *held*: waited 10 s to 60 s, `navigator.onLine` not false, and it ended with no HTTP answer, a `504`, or an event stream without a whole first message. Count + 1.
- *closed by the page within 10 s*, or refused with `429`: count unchanged. The place limit says nothing about the proxy.
- *anything else* (a quick failure, 401, 404, 5xx other than 504, not an event stream, or longer than 60 s because the computer slept): count = 0.
- A whole first message on any stream: count = 0 and the memory is cleared.

The count and the memory belong to `createRunEventStream` (one per page), not to a connection. `reset()` (sign-out) forgets both; a reload starts anew; nothing is
stored in the browser. Waits are measured with `Date.now()` (`performance.now()` may stand still during sleep); each opening is judged once; connections opened together (over 100 pipelines) count as
one round, so a single break can't fill the count. Rejected: learning from the existing "3 failures" (`attempt`): a restart or a break causes that in 3 s. A false memory is cheap: a few extra
`runs/latest` reads until the next stream gets through.

**D3: what the memory does.** While it is set: every new connection starts as `failing`, so `unavailable(true)` is reported when the set is opened and the fallback reads at once.
Setting it (third held opening) marks the current connections that have no accepted stream `failing` at once. Also: when a set is left and returned to within the settling wait, the state is
reported again, since `closeEntry` stops the fallback at zero entries (today it then stays off until the next failure).

**D4: recovery.** The page keeps trying. While the memory is set, an opening starts no sooner than 30 s (plus up to 20 % jitter) after the last one ended or was closed, also across
dashboards, instead of at once per dashboard. So about one opening a minute (25 s + 30 s), as today. On the window's `online` event it tries at once, but not
within 5 s of the last opening's start: at most one extra request per event. (`navigator.connection` is not used: it also fires for speed estimates.) Several connections (over 100 pipelines)
share the wait. The first whole first message clears the memory, stops the fallback and restores normal behaviour, all through today's `accept`.
Without the memory nothing changes: same openings, same backoff, same requests.

**D5: the server's answer.** `LatestRunResponse` gains `finishedRuns: Vector[FinishedRunSummary(runId, status, ageMs)]`, always present, 0 to 2 entries: the newest succeeded and the newest
finished run by completion, once when they are the same. It is what the stream's `latest-runs` sends for one pipeline, from the same `latestFinishedInternalBatch(Set(id))`,
read after the unchanged `findByIdShared` check. Status codes and the old fields stay: `404` for no access, unknown or never run. No grantee learns anything new: the stream names
the same runs to the same callers. No error text is added. Old page + new server: ignores the field. New page + old server: field absent, so it uses the old fields as today.

**D6: the page uses it.** `reconcile` hands `finishedRuns` to `applySnapshot`, the stream's own rules, so a success behind a failed, dry, running or overlapping run is found. On first sight of a
pipeline the margin is 30 s instead of 3 s there: no event will come for a run whose rows were still being stored. Cost: one more refresh on a dashboard opened within 30 s of a run, in the fallback only.

**D7: rows stored late.** A run is recorded as succeeded before its rows are stored; with a stream its event follows. In the fallback no event comes, so storing for longer than the 2 s wait
would leave the cards old for good. So when a read finds, as the newest succeeded run, one the page told *from the record*, it is told once more, as if its event had come (`handleLiveRun`). The next look
is 30 s later. Cost: one more joint read per run, and none where a newer run follows. Not covered: storing that takes over about 30 s; stated in measurements.

**D8: hel2269 "twenty pipelines".** Measured from the CI trace (job 163133082755's run): seeding one by one 7.4 s, first runs 3.8 s, page open to the first card 11.1 s, second runs 5.9 s; the limit struck 0.4 s after the last
run ended, inside the normal 2 s spacing of refreshes. No run was late. Seeding goes out 4 at a time and both rounds of runs 3 at a time (a user may have 3 runs under way). The 30 s limit stays, nothing asserted changes.

## The table (`measurements.md`)

Probe: `matrix.mjs` adapted (scratch only), lane backend and database, loopback proxies on port 0, at most 10 cells at once. Seconds from the finished run to the card, watched 200 s. "Never" or over 120 s is a finding.
1. **Proxy x moment, one finished run:** rows 0 nothing held; 1 headers pass, body held; 2 all held; 3 a byte every 10 s; 4/5 full 4/16 KB blocks; 6 never answered; 7 held 60 s, then let through; 8 let through, held from 60 s on;
   9 cut after 30 s; 10 `504` after 12 s; 11 first message passes, everything later held (every time). Columns: first dashboard, run 5 s after opening; second dashboard (opened at 120 s), run 1 s and 40 s after opening; back on the first, for a run that ended while away. HEL-2276's 75 s and 100 s columns are the learning phase of the first dashboard, which
   does not change; rows 0 and 4 are also measured with 30 pipelines. In row 8 the page has not learned yet at 120 s: the second dashboard is also opened at 260 s there.
2. **What follows the run** (nothing, failed, dry run, one in progress, an overlapping older-started one that ends later and fails, one every 60 s busy for 50 over 10 minutes) x rows 0, 1, 6, 8, on the first dashboard and the second.
3. **Requests** in five minutes: row 0 before and after the change (must match); row 1 in the fallback; the extra requests of `online`.

Row 11 clears the memory each time: expected about 40 s (silence limit), then a new first message names the run.

## Risks / Trade-offs

- A run in the fallback shows within about 30 s (each pipeline is read every 30 s), not at once. Unchanged.
- A proxy that fails quickly (under 10 s) is not remembered; the wait there is at most about 33 s per dashboard.
- A proxy that answers slowly with another error (a 502 or its own page after 20 s) is not remembered: the wait of up to 78 s returns on each dashboard, as today.
- A user who leaves every dashboard within 10 s never teaches the page; each dashboard shows fresh rows when it opens anyway.

## Migration Plan

None. Either side can be deployed first.

## Planner Notes

- Self-approved: the field's name and shape (the stream's), the 10 s and 30 s numbers, D7, the test speed-up.
- Tests (owner's rules): jest for D1 to D4, D6, D7; a backend spec with a real database for D5; the seam fixture `run-sharing/latest-run.json` read by both sides. No new browser test: hel1681 and hel1738 already cover the button in a browser.
- No commit-gate file is touched.
