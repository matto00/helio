<!-- Saved by the driver, 2026-12-28 about 20:50 PST. Last changed 2026-12-24T19:08:11Z. No comments. Word for word, except that issue links are plain ids. -->
# HEL-2258: Seconds-level pipeline schedules with caps, and a live badge
Priority: High. No labels. Project: Helio v0.10. Milestone: Connectors.

## Why

Part of the Twitch-first launch slice of HEL-917 (owner decision, 2026-12-24). "Viewers right now" needs a refresh every few seconds.

## Today (checked on main 1d03d8b9f)

* The schedule form offers seconds, and the backend accepts any interval above zero, such as `1s`.
* The scheduler only looks for due runs every 30 seconds (`SCHEDULER_TICK_INTERVAL_SECONDS`), so a 5-second schedule cannot really run every 5 seconds.
* Each owner may start 10 runs per 60 seconds across all pipelines. One pipeline refreshing every 10 seconds uses 6 of them.

## Scope

* Runs start close to their due time for seconds-level schedules, without putting more load on the database when none exist.
* A minimum interval, and a limit on how many live schedules an account may have, by tier.
* Live runs do not use up the owner's budget for manual and other scheduled runs.
* A pipeline with an AI step or another expensive step cannot be scheduled at seconds level.
* Existing schedules below the new minimum are handled on purpose: say what happens to them and tell the user.
* A small "live" badge on Outputs whose pipeline refreshes every 60 seconds or less.

## Acceptance criteria

* A source that changes shows up on an open dashboard within 10 seconds at the fastest allowed setting.
* A run that is slower than its interval does not pile up: the next one waits or is skipped.
* The limits hold in the API as well as the form, with a clear message.
* With two backend instances, each due run starts once.
* Run history and stored Output history stay bounded when a pipeline runs every few seconds.
* The design states the measured database and memory cost of the fastest setting at the account limit.

## Owner question, in the design

The fastest interval and the number of live schedules per tier are product choices. The lane proposes values with measurements, and the owner decides.

## Out of scope

Waking a stopped server for scheduled work (HEL-2045). An open dashboard keeps the server running; with nobody watching, live refresh can pause.

---
<!-- Added by the driver, 2026-12-28 about 21:45 PST: the ticket's one comment, word for word except that issue links are plain ids. -->
# Comment 1 (by the driver agent)

**Owner decisions, 2026-12-28.** The owner chose these in forms, after the lane's measurements. Written down by the driver agent. "Live" means faster than once a minute.

1. **Fastest interval:** 5 seconds.
2. **Live schedules per account:** free 0, beta 3, owner 10.
3. **Existing schedules under a minute that break a rule** (too fast, over the limit, too expensive): set to 1 minute, with a notice on the schedule that says why. That notice is how the user is told; no email. Those that keep the rules start running at the speed they were set to.
4. **Nobody has had the dashboard open for 5 minutes:** the schedule slows to once a minute, and speeds up again when someone opens it. Its alerts are checked once a minute meanwhile. Visitors on public links don't count as watching.
5. **Sources:** BigQuery, Snowflake, Google Cloud Storage and S3 can't be used with a live schedule. REST, SQL and Twitch can, with a hint about the provider's own limits.
6. **Too expensive for a live schedule:** AI steps (`analyzewithai`, `generatetext`), write-back (`upsertsource`), `convertformat`, more than 20 steps, or more than 1,000 rows. All other step types are allowed.
7. **Adding a step or source that isn't allowed to a live pipeline:** refused everywhere, with a message to slow the schedule first. An editor who isn't the owner has to ask the owner. If a rule breaks another way, such as a tier change, the schedule slows to 1 minute with a notice.
8. **Audit log:** no entry per live run. Setting or changing the schedule is still audited, and the runs stay in the run history.
9. **How open dashboards follow live runs:** one event stream (SSE) stays open for the whole dashboard, and one request fetches the rows for all panels of a finished run. No request limit is raised, and access is still checked for each pipeline. This takes in HEL-2276.
10. **The 10-second line** covers people who have access to the pipeline, plus any delay the provider adds. People with only the dashboard shared to them may wait about 20 seconds. All signed-in viewers see the badge. Public links get no badge; HEL-2259 covers live public pages.

---
<!-- Added by the driver: HEL-2276, the ticket that decision 9 takes in. Word for word, except that issue links are plain ids. -->
# HEL-2276: Dashboards with 7 or more pipelines update late over HTTP/1.1: use one shared run-event stream

An open dashboard keeps one event stream open for each pipeline it shows. Over HTTP/1.1 a browser allows about 6 connections per host, so with 7 or more pipelines the streams use them all. Card data and later streams then have to wait.

**Measured by the HEL-2269 lane over HTTP/1.1, 7 pipelines, new rows within 20 s:** 3 of 7 before HEL-2269, 0 of 7 after it. By the end of the probe both reached 6 of 7. With 6 pipelines all 6 update, and a browser test now guards that.

**Who is affected:** production answers over HTTP/2 (checked 2026-12-25), where this limit does not apply. It does apply to the local dev server, the browser tests, and anyone behind a proxy that only speaks HTTP/1.1.

**Ideas**

* One stream for the whole dashboard that carries the events of all its pipelines. This would also cut the number of open connections on the server.
* A cap on open streams, with the rest checked by polling.

**Done when** a dashboard with at least 20 pipelines updates every card within a few seconds of a run over HTTP/1.1, and access is still checked for each pipeline.

Look at it together with HEL-2273, which changes the same code.

---
<!-- Added by the driver, 2026-12-28 about 21:25 PST: HEL-2258's second comment, word for word. HEL-2276 above is now a ticket of its own, not part of this one. -->
# Comment 2 on HEL-2258 (by the driver agent)

Written by the driver agent, 2026-12-28. The work is split over two tickets, because the parts share almost no files and each is a full review by itself:

* **HEL-2276** delivers decision 9: one event stream for the whole dashboard, and one request for the rows of all panels of a finished run. It lands first.
* **HEL-2258**, this ticket, delivers everything else: the live schedules, their limits and the badge. The 10-second line is proven here, with HEL-2276 already on main.

## Owner decision, 2026-12-29 (form answer; written down by the driver)

Question: "Every run rewrites all saved rows, which fills the database log. How should we cut that?" Answer: "Write only changed rows (Recommended)". The option said: 54 GB a day instead of 144 GB, at most about $64 a month instead of $171. Saved rows take about twice the disk space, and every pipeline run saves its rows this new way, not only live ones.
The 1,000-row limit for live pipelines stays. The migration becomes V179 (HEL-2276 takes V178). HEL-2276 remembers a check per saved table by a version number, so the new way of writing has to raise that version.

## 2026-12-30 (owner, form answer)

How much data may one live run save? "Limit to 1 MB per run (Recommended)": a pipeline that saves more is refused as live, with the same notice as for more than 1,000 rows.

## 2026-12-30, evening (owner, two form answers; written down here by the lane from the driver's message, the driver puts them on Linear)

* "Keep each run's rows" with live runs: "Don't store copies (Recommended)". Live runs store no copy of their rows. All other runs still do. The Output history keeps its numbers.
* Order: "After the release (Recommended)". A security release of main goes out first, without this ticket.
