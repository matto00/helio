# HEL-2276: Dashboards with 7 or more pipelines update late over HTTP/1.1: use one shared run-event stream

## Description

An open dashboard keeps one event stream open for each pipeline it shows. Over HTTP/1.1 a browser allows about 6 connections per
host, so with 7 or more pipelines the streams use them all. Card data and later streams then have to wait.

Measured by the HEL-2269 lane over HTTP/1.1, 7 pipelines, new rows within 20 s: 3 of 7 before HEL-2269, 0 of 7 after it. By the
end of the probe both reached 6 of 7. With 6 pipelines all 6 update, and a browser test now guards that.

Who is affected: production answers over HTTP/2 (checked 2026-12-25), where this limit does not apply. It does apply to the local
dev server, the browser tests, and anyone behind a proxy that only speaks HTTP/1.1.

Ideas: one stream for the whole dashboard that carries the events of all its pipelines (this also cuts the open connections on the
server); or a cap on open streams, with the rest checked by polling. Look at it together with HEL-2273, which changes the same code.

Comment 2 (driver agent, 2026-12-28; replaces comment 1): this ticket is delivered on its own, before HEL-2258. The owner chose
the approach in a form, for live schedules (HEL-2258): one event stream (SSE) stays open for the whole dashboard, and one request
fetches the rows for all panels of a finished run. No request limit is raised, and access is still checked for each pipeline.

Comment 3 (driver agent, 2026-12-28), an owner decision made in a form and written down by the driver agent: the joint request gets
its own cap of 1,200 reads a minute per account and backend instance. A "read" is what one single request does today. The limit of 120
requests a minute stays, and a joint request counts as one of them. The server load at that cap is measured before this lands. Settled
by the driver: events stop within 5 seconds after access or session is gone; an idle stream is cleaned up within 15 seconds.

Owner decision, 2026-12-29 (form answer; written down by the driver). Question: "How should it limit reads of sorted or filtered rows
from very large Outputs?" Answer: "Count more + cheaper (Recommended)". The option said: 24% of one processor. Such a read counts as
several, and the server remembers a check it now repeats. At the limit, panels that sort or filter very large tables update less often,
and the dashboard says so. Needs a small new database table. In detail: a sorted or filtered joint read counts as one more read for each
full 10,000 rows. The migration is V178, and HEL-2258 takes V179.

Owner decisions, 2026-12-29 (form answers, relayed by the driver, who puts them on the ticket), about proxies that hold a streamed answer back:
"Fix both, one more round" (a run found late by the fallback is shown; a stream counts only once its first message is whole). "Accept, add a
follow-up": with few pipelines the new version is slower than today's there (up to about 80 s against 0.5 to 3 s, without words, on
every dashboard opened). "Merge, fix before release": a succeeded run followed by a failed or dry run before the page looks again is
missed there. "Still merge", asked again after the final review widened that gap: a run still in progress hides the success too, and the
cards of a busy pipeline may not update until a reload. All of it goes to HEL-2333, and no release goes out before it.

Driver ruling (comment 4): filters, controls and sort are kept; a table reads its first 200 rows again after a run, as today (HEL-2324).

## Acceptance Criteria

- [ ] A dashboard with at least 20 pipelines updates every card within a few seconds of a run over HTTP/1.1.
- [ ] Access is still checked for each pipeline.
- [ ] The stream stays open across runs, and a dashboard that reconnects catches up on runs it missed.
- [ ] One request fetches the rows of all panels of a finished run, and each viewer's own filters, controls and page still apply.
- [ ] The requests a minute are measured with 1, 3 and 10 pipelines that each finish a run every 5 seconds. All three stay under
      the account limit of 120.
- [ ] When access is taken away or the session ends, the open stream stops sending that pipeline's events (within 5 seconds), and an
      idle stream is cleaned up within 15 seconds.
- [ ] No existing request limit is raised. The joint request has its own cap of 1,200 reads a minute per account and instance.
- [ ] Processor and memory for one account at 1,200 reads a minute are measured next to today's behaviour at 120.
- [ ] A read refused by the cap never shows the user an error, nor old data without a hint (driver, 2026-12-28).
- [ ] A sorted or filtered joint read counts as one more read for each full 10,000 rows, and the server remembers the "may this column be
      filtered" check until the rows are written again, however they are written (owner, 2026-12-29). Measured as built, with both parts.

## Out of scope

Public pages stay as they are (HEL-2259). HEL-2273 stays its own ticket; its gaps must not get worse. Live schedules are HEL-2258.
No feature flag, no production setting, no migration beside V178.
