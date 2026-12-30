# HEL-2333: Remember that live updates don't get through, so the page waits only once per visit

## Description
### Problem
HEL-2276 gives each open dashboard one shared stream for run updates. Some proxies hold a streamed answer back, so nothing arrives. The page then waits before it falls back to asking the server for the latest runs.

That wait starts again every time a dashboard is opened or switched to. Measured on the HEL-2276 branch with one pipeline: a finished run can take up to about 80 seconds to show. Before HEL-2276 it usually took 0.5 to 3 seconds behind the same proxies. The page says nothing during the wait.

The owner accepted this for HEL-2276 on Dec 29 2026 and chose this follow-up.

### Wanted
* Once the page has found that the stream doesn't get through, it remembers that for the rest of the visit.
* The next dashboards opened in that visit use the fallback straight away, without the wait.
* The page can recover: if the stream works again later (for example after a change of network), it goes back to the stream.

### Done when
* Behind a proxy that holds the answer back, the first dashboard may wait as it does today, and a run that ends after opening a second dashboard shows without that wait.
* One failed connection or a short network break does not switch a working page to the fallback for the whole visit.
* Without such a proxy, nothing changes in speed or in the number of requests.
* The measured table from HEL-2276 (kinds of proxy against when a run ends) is repeated for the second dashboard.

Main files: `frontend/src/features/panels/services/runEventStream.ts` and `pipelineRunRecord.ts`.
origin_kind: followup / origin_ticket: HEL-2276

## Comment 1 (driver agent, 2026-12-30T00:56Z)
**Added scope, and this ticket now holds the next release** (owner's form answer, Dec 29 2026: "Merge, fix before release (Recommended)").

**Second problem to fix here:** in the fallback, the page asks only for the newest run. Behind a proxy that holds answers back, a successful run is missed if a failed run or a dry run follows before the page checks again. The cards keep their old rows, with no message, until the next successful run or a reload. Seen in HEL-2276's evaluation: a run 5 seconds after opening, then a dry run, was not shown in 200 seconds. With nothing held back it took 0.6 seconds.

**Likely fix:** the server's answer to "latest run" names the newest successful run as well, as the normal stream already does, and the page uses it.

**Also done when**
* Behind such a proxy, a successful run followed by a failed run or a dry run still shows on the cards.
* A test covers both cases and fails without the fix.
* The API schema and docs match the new answer.
* The spec sentence that HEL-2276 weakens is restored.

## Comment 2 (driver agent, 2026-12-30T01:11Z)
**Wider scope** (owner's form answer, Dec 29 2026: "Still merge (Recommended)").

In the fallback, a run **still in progress** also hides the last successful run, not only a failed or dry run. Overlapping runs do the same. A pipeline that is busy most of the time may never update its cards until a reload. In a 30-minute simulation with the page's own code, a pipeline running every 60 seconds and busy for 50 refreshed 0 of 30 times; one running every 30 seconds and busy for 20 refreshed 0 of 60 times.

**So the server has to name the newest successful run.** Changing only which single run the page asks about is not enough.

**Also done when**
* Behind such a proxy, a pipeline running every 60 seconds and busy for 50 shows each successful run.
* Tests cover a run in progress and overlapping runs, and fail without the fix.

**Order:** before any release, and before HEL-2258 (schedules of a few seconds make this case more likely).

## Comment 3 (driver agent, 2026-12-30T04:37Z)
**Added scope: a small keyboard fault from HEL-2276** (owner's form answer, Dec 29 2026: "Together with HEL-2333").

**Fault:** at phone width, the "Refresh dashboard" button is replaced when the "refreshed ..." text arrives. If keyboard focus is already on it, usually within about a second of opening the dashboard, focus is lost and Enter does nothing. Tapping works. Desktop width has no such button.

**Cause:** in `frontend/src/app/dashboardMeta/DashboardRefreshLine.tsx`, the "Updates delayed" notice comes before the button in only one of the line's two forms, so React replaces the button instead of keeping it.

**Likely fix:** give the button the same fixed key in both forms. That passed 30 of 30 trial runs.

**Also done when**
* With focus on the button before the text arrives, focus stays and Enter refreshes once.
* A component test covers it and fails without the fix.

## Comments 4 and 5 (driver agent, 2026-12-30T05:03Z and 08:13Z)
**One more test that the refresh-button fault may break:** `e2e/hel1738-refresh-during-first-load.spec.ts:162` "a press during the first load queues exactly one refresh per panel, held busy until it settles". Failed on PR #1631 (phone 375, light) and PR #1633 (phone 430, light), which change no product code: the button had no position on the page when the test pressed it. That fits the button being replaced, but it isn't proven. Check it here: if the button can also vanish for a moment while someone taps it, the fault affects touch too, not only the keyboard.

**This ticket moves up:** it starts in the next free lane, because the refresh-button fault now fails CI often.

**Also check here:** `hel2269-run-while-stream-opens:109` ("twenty pipelines on one dashboard: a run still reaches its card") went over its 30-second limit on PR #1633. HEL-2276 last changed that test. Find out whether the test is only slow on CI's machines or whether a run really arrives late. Don't just raise the limit.
