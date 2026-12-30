# HEL-2276 measurements

## C4 applies: case (b) is far over a quarter of one processor

At 1,200 joint reads a minute, sorted and filtered reads on a 50,000-row Output cost **125.5 % of one processor**
(backend plus Postgres, minus idle), five times the 25 % line. Plain chart panels cost 18.4 % (under the line). Nothing
was tuned in response; the decision is the driver's.

The cost is the query, not the joint request: the same read as a single request already costs about 50 ms of Postgres
processor time on unchanged main (16.5 % of one processor at 120 a minute), and the cap multiplies the number of reads
by ten.

## Method

- Desktop, 6 cores / 12 threads. Backend from `scripts/e2e-backend.sh lane-start` (forked JVM, 2 GB heap), scheduler
  tick 1 s, run limits raised, no model key, lane database. Vite dev server, HTTP/1.1. "Before" is the planning commit
  (main's code); "after" is this branch's backend.
- Other delivery lanes were running. Load average was about 0.4 to 1.3 during the "before" load windows and 2 to 9
  during the "after" ones, so **latencies before and after are not directly comparable**; processor time is less affected.
- Browser probe (from HEL-2258's): `browser-probe.mjs`; load script: `load.mjs`; both in
  `.concertino/scratch/HEL-2276/probes/`. Raw output, one JSON line per run: `browser-results.jsonl` and
  `load-results.jsonl` beside them (labels `before*`, `after*`).
- Processor time: `utime + stime` from `/proc/<pid>/stat` over the window. Backend = the forked JVM. Postgres = the
  client sessions of the lane database (`pg_stat_activity`, psql excluded); no parallel worker was launched in any run
  (`pg_stat_database`). A cross-check over every Postgres process on the machine agreed within 1.3 points.
- All percentages are a share of ONE processor.

## Before: requests, refusals, change to screen (main, HTTP/1.1, 1280 px, 3 panels a pipeline)

Pipelines run every 5 s; pipeline 0's source is changed at random moments for about 60 s.

| Panels       | Pipelines | Requests a minute | Refused (429) in the window | Changes seen | Median / slowest (s) | Never seen (30 s) |
| ------------ | --------- | ----------------- | --------------------------- | ------------ | -------------------- | ----------------- |
| table        | 1         | 105               | 0                           | 12           | 3.0 / 4.6            | 0                 |
| table        | 3         | 118               | 45                          | 4            | 3.6 / 4.4            | 2                 |
| table        | 10        | 233               | 190                         | 1            | 12.6 / 12.6          | 2                 |
| metric/chart | 1         | 126               | 14                          | 12           | 3.6 / 14.6           | 0                 |
| metric/chart | 3         | 140               | 64                          | 4            | 3.5 / 4.0            | 2                 |
| metric/chart | 10        | 253               | 185                         | 1            | 9.3 / 9.3            | 2                 |

"Requests a minute" counts refused requests too.

**20 pipelines, one table panel each** (no schedule; every source changed and every pipeline run once, 5 rounds, each
card watched for 20 s): cards updated per round **0, 0, 6, 6, 0 of 20**, with no 429. All 20 titles had loaded.

## Load: one account

Case (a): chart panels, plain. Rows of a chart and a metric Output, their history, and the pipeline summary (3:3:1),
500 source rows, 30 runs of history. Case (b): rows of a table Output with a sort and an `eq` filter, and rows of a
metric Output with an `eq` filter (1:1), over 50,000 rows. 30 s warm-up, then 120 s measured. "Before" sends single
requests, one every 505 ms. "After, joint" sends 40 reads every 2 s; "two tabs" is two such senders.

| Run                        | Reads a minute | Backend % | Postgres % | **Minus idle %** | Backend RSS max (MB) | Postgres session memory max (MB) | Read median / p95 / slowest (ms) | Other user's read median / slowest (ms) |
| -------------------------- | -------------- | --------- | ---------- | ---------------- | -------------------- | -------------------------------- | -------------------------------- | --------------------------------------- |
| before, idle               | 0              | 6.9       | 0.3        | -                | 1035                 | 49                               | -                                | 44 / 81                                 |
| before, (a) 120 single     | 119            | 13.9      | 0.5        | **7.2**          | 963                  | 49                               | 44 / 47 / 56                     | 44 / 51                                 |
| before, (b) 120 single     | 118            | 14.0      | 9.7        | **16.5**         | 955                  | 60                               | 92 / 107 / 129                   | 45 / 80                                 |
| after, idle (warm)         | 0              | 5.0       | 0.3        | -                | 968                  | 33                               | -                                | 49 / 89                                 |
| after, (a) 120 single      | 119            | 14.7      | 0.5        | **9.9**          | 969                  | 31                               | 49 / 56 / 90                     | 47 / 66                                 |
| after, (b) 120 single      | 118            | 15.4      | 10.4       | **20.5**         | 970                  | 31                               | 100 / 126 / 153                  | 48 / 86                                 |
| after, (a) 1,200 joint     | 1,197          | 21.9      | 1.8        | **18.4**         | 1020                 | 30                               | 99 / 171 / 311                   | 59 / 516                                |
| after, (b) 1,200 joint     | 1,198          | 22.4      | 108.4      | **125.5**        | 884                  | 41                               | 493 / 905 / 1515                 | 60 / 352                                |
| after, (a) two tabs at cap | 1,198          | 19.5      | 1.7        | **15.9**         | 964                  | 33                               | 88 / 140 / 181                   | 54 / 125                                |
| after, (b) two tabs at cap | 1,218          | 19.6      | 101.5      | **115.8**        | 973                  | 42                               | 490 / 1406 / 1749                | 53 / 97                                 |

- "Minus idle" after uses the warm idle run (5.3 %). A first "after" idle run taken 10 s after the backend started read
  19.1 %, which is start-up compilation; subtracting it would understate every after figure, so it is not used.
- A joint read's time is from sending its batch to its line arriving, queueing included.
- **3 reads at a time can reach 1,200 a minute in both cases** (1,197 and 1,198).
- Two tabs: both were served (1,240 / 1,160 lines in case (a), 1,320 / 1,120 in case (b) over 120 s). All 60 and 59
  refusals were the budget's (`Retry-After` 1 or 2); none was the 2-requests-at-a-time gate.
- Postgres memory is the sessions' private memory (`RssAnon`), without `shared_buffers` (128 MB).

## After: the page on the new routes (run 2)

Same probe, same desktop, no full backend suite running (load average 0.6 to 3). The probe gained fields only (reads and
time of joint requests) and a mode for joint requests per announcement. Backend at 12 s idle check.

### FIXED in run 3 (history): 10 pipelines, in the first minute after opening

This was the page before task 3.7 (the opening join). Its numbers are kept; the current ones are under "After the opening
join" below.

**With 10 pipelines of 3 panels, both panel kinds miss the 10 s line** in the probe's window (12 to 72 s after opening).
Cause, confirmed with a logging run (`dbg-10-pipelines-429.txt`): opening the dashboard itself takes **111 requests in
10 s** (30 rows, 30 Output metadata, 30 assertion status, 10 summaries and the rest), so a joint read a few seconds later
is refused by the **general limit of 120 a minute** (not the new read cap) with `Retry-After: 52`. The page waits that
long, as D11 says, and shows "Updates delayed". The probe empties the server's limit at 12 s, which a page already waiting
does not see. Old rows stay, no error shows, and the newest rows arrive when the wait ends. The limit and D11 are unchanged.

| Panels       | Pipelines | Requests a minute | Refused (429) in the window | Changes seen | Median / slowest (s) | Never seen (30 s) | Reads a minute | Joint read median / slowest (ms) |
| ------------ | --------- | ----------------- | --------------------------- | ------------ | -------------------- | ----------------- | -------------- | -------------------------------- |
| table        | 1         | 12                | 0                           | 12           | 3.3 / 4.7            | 0                 | 47             | 57 / 59                          |
| table        | 3         | 14                | 0                           | 12           | 3.2 / 6.0            | 0                 | 146            | 68 / 76                          |
| table        | 10        | 6                 | 0 (1 before it)             | 4            | 2.4 / **21.1**       | **1**             | 111            | 78 / 98                          |
| metric/chart | 1         | 12                | 0                           | 12           | 3.9 / 4.2            | 0                 | 74             | 56 / 60                          |
| metric/chart | 3         | 24                | 0                           | 12           | 3.5 / 4.5            | 0                 | 230            | 60 / 82                          |
| metric/chart | 10        | 6                 | 0 (before it)               | 2            | 24.4 / **24.4**      | **1**             | 103            | 72 / 126                         |

**Extra run, not the same probe:** 10 pipelines with the warm-up lengthened from 12 s to 75 s, so the window starts after
the first minute (`after-extra-warm75`). All three goals are met there.

| Panels       | Pipelines | Requests a minute | Refused | Changes seen | Median / slowest (s) | Never seen | Reads a minute | Joint read median / slowest (ms) |
| ------------ | --------- | ----------------- | ------- | ------------ | -------------------- | ---------- | -------------- | -------------------------------- |
| table        | 10        | 24                | 0       | 11           | 3.6 / 5.3            | 0          | 432            | 61 / 98                          |
| metric/chart | 10        | 24                | 0       | 9            | 3.8 / 7.4            | 0          | 732            | 87 / 112                         |

A joint read's time is the whole request, as the browser saw it.

### 20 pipelines, one table panel each

All **20 of 20 cards updated in every one of the 5 rounds**, median about 2.2 s, slowest 2.24 s (the 2 s gap between
refreshes plus the reads), 2 joint requests a round, no 429, one stream. Before: 0, 0, 6, 6, 0 of 20. Joint read median 86 ms,
slowest 101 ms.

### Joint requests per announcement, 6x CPU throttling (3 pipelines, 3 table panels each)

| A run of                 | Joint requests in 5 rounds | Reads in them                  | Other requests (beside the run posts) |
| ------------------------ | -------------------------- | ------------------------------ | ------------------------------------- |
| one pipeline             | 1, 1, 1, 1, 1              | 4 each (3 rows, 1 summary)     | 0                                     |
| all 3 pipelines at once  | 2, 2, 1, 1, 1              | 14+7, 8+4, 12, 12, 12          | 0                                     |

## After the opening join (run 3, tasks 3.7 and 5.9)

10 pipelines, 3 panels each, every pipeline every 5 s. Schedules are on before the page opens. The server's limit is
emptied once, before the first navigation, and never after it: every request from that navigation on is counted. Backend
as in the earlier measurements (run limit out of the way). No full backend suite was running; the machine was shared (load
average 2 to 9). Probe `open-probe.mjs`, raw lines in `open-results.jsonl`.

| Case                                        | Panels       | Requests in the first minute | Refused (429) | Changes timed | Median / slowest (s) | Never seen (30 s) |
| ------------------------------------------- | ------------ | ---------------------------- | ------------- | ------------- | -------------------- | ----------------- |
| open, changes from 12 s to 72 s             | table        | **91**                       | **0**         | 12            | 4.4 / **5.5**        | 0                 |
| open, changes from 12 s to 72 s             | metric/chart | **94**                       | **0**         | 12            | 3.9 / **4.7**        | 0                 |
| open, reload at 15 s                        | table        | 140                          | 20            | 1             | 24.3 / 24.3          | 1                 |
| open, reload at 15 s                        | metric/chart | 156                          | 36            | 2             | 21.7 / 21.7          | 1                 |
| open, second dashboard at 12 s, back at 20 s | table       | 192                          | 72            | 3             | 4.3 / 10.4           | 1                 |
| open, second dashboard at 12 s, back at 20 s | metric/chart | 208                         | 88            | 1             | 21.7 / 21.7          | 1                 |

The goals are met for one opening. **Two openings of 30 panels, or two dashboards of 30, in one minute still pass 120.**
Recorded and left, as ruled. In those cases the rows and assertion status of every opening are still single requests
(60 and 60 for a reload), a refused opening request falls back to single ones (as designed), and pipeline summaries go
singly when switching between two dashboards that share pipelines (they are asked for before the new panel list arrives:
20 requests). Old values stay on screen and catch up when the wait ends.

A first try on the browser-test backend, which keeps 10 pipeline runs a minute, is not counted: its schedules stopped
(`open-results-invalid-runlimit.jsonl`).

### Time from navigation to the last card's content, 30 panels, no schedules

Median of 5 openings, each with the browser's stored copy removed. "Before" is the page of commit `4ae5eb5d0` (run 2,
without the opening join); "main" is the page before this ticket. Same backend for all three.

| Panels       | Round | main (s) | run 2, before (s) | now (s) |
| ------------ | ----- | -------- | ----------------- | ------- |
| table        | 1     | 3.87     | 3.68              | 3.40    |
| metric/chart | 1     | 4.10     | 3.82              | 4.18    |
| metric/chart | 2     | 3.83     | 3.83              | 3.54    |
| metric/chart | 3     | 4.15     | 4.09              | 3.68    |

Opening did not get slower. One chart round was higher than before (4.18 against 3.82 s); the two repeats, run
alternately, were lower.

## Options for case (b) of the load question (throwaway worktree, nothing of it is in this branch)

One account asks for 1,200 joint reads a minute, sorted and filtered, over 50,000 rows. One run of 90 s each, after 20 s
of warm-up; another agent used the machine. Idle subtracted is a warm idle run (5.9 %); the backends had been up for about
two minutes, so their share still holds some start-up work. Labels `trial-*` in `load-results.jsonl`.

| Option                                         | Backend % | Postgres % | **Minus idle %** | Reads a minute | Read median (ms) |
| ---------------------------------------------- | --------- | ---------- | ---------------- | -------------- | ---------------- |
| as built                                       | 29.5      | 92.0       | **116**          | 1,202          | 425              |
| (a) one more read per full 10,000 rows         | 24.1      | 23.2       | **41**           | 240            | 527              |
| (b) one large read at a time                   | 31.8      | 87.1       | **113**          | 857            | 2,977            |
| (d) remember whether a column may be filtered  | 28.9      | 49.1       | **72**           | 1,202          | 275              |
| (a) and (d)                                    | 19.5      | 10.4       | **24**           | 241            | 286              |

Case (a), plain chart panels, stayed at about 1,190 reads a minute without a refusal under every option.

## D13 as built: both load cases again (commit `ba5d61dfb`, merged with main)

Same script and seeded data as above (`load.mjs`, one sender of 40 reads every 2 s, 1,200 a minute asked). Backend
warmed for 3 minutes under the same load before the first run of each case, 10 s before the second; 90 s measured. No
full backend suite was running; other lanes were (load average 3 to 6). Warm idle was run twice, after case (b) (6.5 %)
and after case (a) (5.3 %); **the lower one is subtracted from every run**, which gives the higher figures. Labels `d13-*`
in `load-results.jsonl`.

| Run                                  | Reads a minute answered | Backend % | Postgres % | **Minus idle %** | Read median / p95 (ms) | Other user's read median (ms) |
| ------------------------------------ | ----------------------- | --------- | ---------- | ---------------- | ---------------------- | ----------------------------- |
| (b), 1st                             | 187                     | 11.7      | 8.5        | **14.9**         | 298 / 499              | 60                            |
| (b), 2nd                             | 211                     | 9.4       | 9.1        | **13.2**         | 271 / 463              | 53                            |
| (b), rows without a version row      | 185                     | 9.7       | 7.3        | **11.7**         | 248 / 420              | 51                            |
| (a), 1st                             | 1,202                   | 16.7      | 1.7        | **13.1**         | 91 / 130               | 57                            |
| (a), 2nd                             | 1,202                   | 15.4      | 1.6        | **11.7**         | 81 / 124               | 55                            |

**Under 25 % of one processor in every run** (C4's line for stopping was 27 %). Case (b) is held to about 200 reads a
minute by the price (each read of the 50,000-row Output counts 6); the rest of the 1,200 a minute asked is refused with
`Retry-After` 12. Plain chart panels are not refused and keep all 1,200.

## 10 pipelines: how much of the delay is this change's (commit `7c551fce1`)

Asked after the final review saw one slow run (median 9.5 s, slowest 14.1 s; its repeat 3.8 / 4.7 s). Two runs of 90 s, 10
pipelines with 3 table panels each, 5 s schedules, 1 s scheduler tick, no full suite running. Every source changes once a
second; a loop in the database notes when each new value is readable (every 50 ms), the page notes when each card shows it
(every 50 ms). Probe `delay-probe.mjs`, raw lines in `delay-results.jsonl`.

| Milliseconds, median / p95 / slowest                       | 1st run               | 2nd run               |
| ---------------------------------------------------------- | --------------------- | --------------------- |
| **rows readable -> card shows them (this change's part)**  | 1,279 / 2,366 / 2,461 | 2,316 / 2,368 / 2,386 |
| value written to the source -> rows readable (server)      | 640 / 1,048 / 5,190   | 546 / 1,301 / 1,301   |
| between two finished runs of one pipeline (server)         | 5,179 / 5,207 / 5,226 | 5,168 / 5,182 / 5,185 |
| card updates measured / requests in the window / refused   | 549 / 109 / 0         | 540 / 109 / 0         |
| load average, 1 minute                                     | 6.7 down to 4.1       | 4.3 to 5.2            |

- This change's part is the 2 s between two refreshes plus the reads: **2.5 s at most in these runs**. It exceeds 10 s only in
  two known cases: a refused refresh (the page then says "Updates delayed"), and a refresh that never gets an answer.
- A change made just after a run started waits one interval more: about 5.2 + 2.5 s, under the 10 s line. The 5,190 ms in the
  first run's second row is that wait.
- A card that never showed a value would not appear in these figures; the count of card updates shows this did not happen.
- The slow run was not reproduced. For that run the review recorded the server finishing each pipeline's runs 10 to 15 s
  apart instead of 5, which accounts for its figures; why the server was late is not known. The time between two runs here
  equals the one before this change (5.18 s with 10 pipelines, HEL-2258's planning measurements).
- The 10 s line is HEL-2258's promise (source change to screen, for a pipeline that runs every 5 s).

## Held-back streams

A proxy or virus scanner that holds an answer back. A stream counts as accepted when its whole first message
(`latest-runs`) is here; the headers have 25 s, and the message 25 s more, which bytes and comments do not restart.

**One run ends and no other follows: seconds from the finished run to the card.** A loopback proxy that touches only the
run stream; one user, dashboard and proxy per cell; 1280 wide; each cell watched up to 200 s. "Branch" is `ab0231aa0`,
"main" is `74798d572` with its own page and server. The run ends 5, 40, 75 or 100 s after opening, or 240 s after
("renewal": the branch server's `reopen`; main has no renewal, its stream closes after each run, so there the column is
only a late run). "Switch": at 120 s the user opens a second dashboard, a run of each ends 1 s later; "2nd" is its card,
"back" is the first dashboard's card after going back to it, counted from the click.

| How the stream is held, 1 pipeline | Side   | 5 s   | 40 s  | 75 s  | 100 s | renewal | switch: 2nd / back |
| ---------------------------------- | ------ | ----- | ----- | ----- | ----- | ------- | ------------------ |
| 0 nothing held                     | branch | 0.5   | 0.5   | 0.5   | 0.5   | 0.5     | 0.6 / 2.7          |
|                                    | main   | 0.5   | 0.5   | 0.5   | 0.5   | 0.5     | 0.6 / 2.7          |
| 1 headers pass, body held          | branch | 75.5  | 40.5  | 6     | 10.5  | 20.5    | 80.1 / 81.2        |
|                                    | main   | 0.5   | 0.5   | 0.5   | 0.5   | 0.5     | 0.6 / 2.6          |
| 2 whole answer held                | branch | 76    | 41    | 5.5   | 10.5  | 20.5    | 80.1 / 81.2        |
|                                    | main   | 0.5   | 0.5   | 0.5   | 0.5   | 0.5     | 0.6 / **never**    |
| 3 one byte every 10 s              | branch | 75.5  | 41    | 5.5   | 11    | 20.5    | 80.1 / 80.7        |
|                                    | main   | 0.5   | 0.5   | 0.5   | 0.5   | 0.5     | 0.6 / 2.7          |
| 4 full 4 KB blocks only            | branch | 75.5  | 40.5  | 6     | 10.5  | 20.5    | 80.1 / 81.1        |
|                                    | main   | 0.5   | 0.5   | 0.5   | 0.5   | 0.5     | 0.6 / 2.7          |
| 5 full 16 KB blocks only           | branch | 75.5  | 40.5  | 5.5   | 10.5  | 21      | 80.1 / 81.2        |
|                                    | main   | 0.5   | 0.5   | 0.5   | 0.5   | 0.5     | 0.6 / 2.7          |
| 6 opening never answered           | branch | 75.5  | 40.5  | 5.5   | 10    | 20.5    | 79.6 / 81.2        |
|                                    | main   | **never** | **never** | **never** | **never** | **never** | **never** / **never** |
| 7 held 60 s, then let through      | branch | 57.5  | 22.5  | 0.5   | 0.5   | 0.5     | 0.6 / 2.6          |
|                                    | main   | 55.5  | 20.5  | 0.5   | 0.5   | 0.5     | 0.6 / 2.7          |
| 8 let through, held from 60 s on   | branch | 0.5   | 0.5   | 80.5  | 56    | 5.5     | 80.1 / 81.2        |
|                                    | main   | 0.5   | 0.5   | 0.5   | 0.5   | 0.5     | 0.6 / 2.7          |
| 9 cut after 30 s, each time        | branch | 0.5   | 0.5   | 0.5   | 0.5   | 0.5     | 0.6 / 2.7          |
|                                    | main   | 0.5   | 0.5   | 0.5   | 0.5   | 0.5     | 0.6 / 2.7          |

| How the stream is held, 30 pipelines | Side   | 5 s       | 40 s      | 75 s      | 100 s     | renewal   | switch: 2nd / back |
| ------------------------------------ | ------ | --------- | --------- | --------- | --------- | --------- | ------------------ |
| 0 nothing held                       | branch | 0.5       | 0.5       | 0.5       | 0.5       | 0.5       | 0.6 / 3.2          |
|                                      | main   | **never** | **never** | **never** | **never** | **never** | 0.6 / **never**    |
| 4 full 4 KB blocks only              | branch | 106.7     | 72.1      | 37.5      | 12        | 20.5      | 80.1 / 110.8       |
|                                      | main   | **never** | **never** | **never** | **never** | **never** | 0.6 / **never**    |
| 5 full 16 KB blocks only             | branch | 106.6     | 71.1      | 37        | 11        | 21        | 80.1 / 110.8       |
|                                      | main   | **never** | **never** | **never** | **never** | **never** | 0.6 / **never**    |

- **Branch:** no cell is "never"; the longest is 111 s. 0.5 is the measurement's own step. That holds because each cell has
  ONE run. **Known gap** (evaluation 9, final review 5): when a failed run, a dry run or a run STILL IN PROGRESS follows the
  succeeded one before the page looks at `runs/latest` (within about 80 s of opening, or 30 s later on), the fallback sees
  only the later run. The cards keep their old rows, without words, until a look finds a succeeded run as the latest, or
  until a stream works. A pipeline that is busy most of the time can stay hidden for good: with the page's code and a
  simulated clock, 30 minutes, every 60 s and busy for 50 s: 0 of 30 runs shown; every 30 s and busy for 20 s: 0 of 60.
  Seen in the app, body held: a run at 5 s and a dry run right after it, and a success with a run in progress after it:
  neither shown in 200 s; nothing held: 0.6 and 0.4 s. Not measured on main. The owner accepted the gap, first
  as "a failed or dry run follows", then in this wider form ("Still merge"), and the slower case below, on 2026-12-29;
  both go to HEL-2333, before the next release.
- **Where the branch is slower than main:** rows 1 to 5 and 8. Main opens one stream per pipeline and the server closes it
  when the run ends, so a proxy that holds an answer until it is complete releases it at once. The branch's stream stays
  open, so such a user waits for the fallback: up to about 80 s (1 pipeline) or 111 s (30), and again on every dashboard
  opened or returned to.
- **Where main is worse:** an opening that is never answered (row 6), and 30 pipelines even with nothing held: one stream
  per pipeline is more than the browser's 6 connections over HTTP/1.1 and passes the 120 requests a minute (186 openings
  and about 185 reads in a cell). Production answers over HTTP/2, where only the second applies; that was not measured.
- Cells run once, up to 40 side by side. Run again with the same result: branch rows 4 (30: 5 s, switch), 5 (30: 75 s,
  100 s), 1 (switch), 8 (75 s); main rows 2 (switch, renewal) and 4, 5 (30). Some 30-pipeline cells first failed for
  the probe's own reasons (16 such pages at once were too slow; main's page left no request for the probe's run) and
  were measured again, a few at a time. Probe: scratch `matrix.mjs`, not committed.

**Slow connections** (from the sizes, not measured at these speeds): the first message is about 200 bytes a pipeline, so
it misses the 25 s below about 10 B/s with 1 pipeline, 250 B/s with 30, 800 B/s with 100. Such a connection stays in the
fallback; cards still update there, from short `runs/latest` requests.

**What jest shows** (`pipelineRunFanout.held.test.ts`; on the earlier code `red-run/run11-*` and `run12-*`):

- **a.** Accepted at the whole first message, not at the headers or a `:`; the old stream is closed then.
- **b.** On the server's `reopen` and on a changed set of pipelines, the old stream stays and keeps delivering while the
  new one has no whole message (10 s); no failure is counted, no extra stream is asked for, no `runs/latest` is read,
  and each run is told once, including one only the new stream's snapshot names.
- **c.** A first message after 20 s is no failure, nor is a 100-pipeline one that takes 24 s to come through. Three
  streams past the limit start the fallback (never answered, single bytes, or only a first part); it keeps opening
  streams and stops reading `runs/latest` at a whole message of one. Its first read tells of a run that ended before it.
- **e.** At most 8 unanswered streams are asked for in the first 270 s (the server ends each at 270 s), at most 5 in each
  270 s after. A tab already reading `runs/latest` goes on when its next stream is refused with 429.

**Older browser figures, taken at `947a9058c`** (accepted at the first byte then). Their one change came 100 s after
opening, so they did not show that a run ending before the fallback's first read, about 80 s after opening, was never
announced there (`skeptic-final-4.md`, fixed in `ab0231aa0`).

**In the browser:** a proxy on loopback holding back only the run streams (`held-proxy.mjs`, after `skeptic3/buf.mjs`),
runs by 30 s schedules, held 5 minutes, then released. "body" passes the headers and drops the server request when the page
gives up; "all" holds the headers too and keeps the server request open. 1 pipeline has 1 table panel, 10 have 30.

| Case      | `runs/latest` first read | One change to every card (s), first / median / last | Stream back after release | Streams open at the server, most | 429s |
| --------- | ------------------------ | --------------------------------------------------- | ------------------------- | -------------------------------- | ---- |
| 1, body   | 84 s after opening       | 41                                                  | 32 s                      | 1                                | 0    |
| 1, all    | 84 s                     | 41                                                  | 34 s                      | 7                                | 0    |
| 10, body  | 84 s                     | 21 / 45 / 49, 10 of 10                              | 40 s                      | 1                                | 0    |
| 10, all   | 83 s                     | 22 / 46 / 50, 10 of 10                              | 41 s                      | 7                                | 0    |

"One change" is a second run of the probe: the values change once, 100 s after opening. From a finished run to the card
took 17 to 28 s in the fallback; after the release, 0.2 s with 1 pipeline and 2.4 s with 10. Each case held 8 streams in
all. For about the first 84 s the cards keep their old rows **with no words**: nothing was refused. That wait starts again
with every dashboard the user opens (evaluation 8: 79 s on the next one), not once per visit. The 17 to 28 s count only
values that reached a card (3 to 9 of 10 cards showed each single value, the others the next one): "one change to every
card within 50 s" is the figure to quote.

**d. Requests while falling back**, per minute, 10 pipelines, 30 panels (counted from the 2nd to the 5th minute):

| What                                      | A minute | Counts against             |
| ----------------------------------------- | -------- | -------------------------- |
| `runs/latest` (single requests)           | 20       | the general limit of 120   |
| `run-reads` requests                      | 13       | the general limit of 120   |
| stream openings                           | about 1  | the general limit of 120   |
| other                                     | 0.7      | the general limit of 120   |
| **sum**                                   | **35**   | **of 120**                 |
| reads inside those `run-reads`            | 106      | the joint limit of 1,200   |

With 1 pipeline: 2 + 2.3 to 2.7 + about 1 + 0.7, about 7 of 120, and 5 of 1,200. Running every 5 s instead of 30 does not
raise these: the fallback reads each pipeline once in 30 s. From the code, not measured: `runs/latest` is at most 60 a
minute (one a second, D8) and refreshes start 2 s apart, so at most 30 `run-reads` a minute: under 120 with many more
pipelines, for one tab.

**e. Places.** A proxy that keeps the server requests leaves at most 8 of the account's 20 places held by one tab (7 seen).
So two such tabs fit; a third can be refused. A tab refused on its first opening has no failure counted yet: it says
"Updates delayed" after 3 s, waits `Retry-After`, and starts reading `runs/latest` only after it has had places and failed
three times, up to about 6 minutes later. One tab can also fill the places alone when its user changes dashboards every few
seconds (from the code). Not changed here.
