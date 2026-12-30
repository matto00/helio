# Measurements

Raw results, probe scripts and runner output are in the main checkout under `.concertino/runs/HEL-2333/evidence/`
(`probes/`, `button/`, `e2e/`, `mutations/`, `stored-late/`).

## The proxy tables

Probe `probes/matrix.mjs` (adapted from HEL-2276's), this branch's page and backend, the lane database, one loopback
proxy per cell, at most 10 cells at once, one browser, one desktop. Seconds from the finished run to the card, watched
200 s. No cell read "never". The longest was 106.1 s (30 pipelines behind full 4 KB blocks, first dashboard).

Rows: 0 nothing held; 1 headers pass, body held; 2 all held; 3 a byte every 10 s; 4 and 5 full 4 KB and 16 KB blocks;
6 never answered; 7 held 60 s, then let through; 8 let through, held from 60 s on; 9 cut after 30 s; 10 `504` after 12 s;
11 first message passes, everything later held.

### 1. One finished run (`probes/table1.jsonl`)

"Second" is another dashboard, opened 120 s after the first; the run ends 1 s or 40 s after it was opened. "Back" is the
first dashboard again, for a run that ended while it was away, timed from the return.

| Row                  | First, run at 5 s | Second, 1 s | Back | Second, 40 s |
| -------------------- | ----------------- | ----------- | ---- | ------------ |
| 0                    | 0.5               | 0.6         | 2.6  | 0.5          |
| 1                    | 75.5              | 31.6        | 2.7  | 22.5         |
| 2                    | 75.5              | 31.6        | 2.6  | 22.5         |
| 3                    | 76.0              | 31.6        | 2.6  | 22.5         |
| 4                    | 75.5              | 31.6        | 2.6  | 22.5         |
| 5                    | 75.5              | 31.6        | 2.6  | 22.5         |
| 6                    | 76.1              | 31.6        | 2.6  | 22.5         |
| 7                    | 57.6              | 0.6         | 2.6  | 0.5          |
| 8                    | 0.5               | 53.1        | 2.6  | 14.0         |
| 8, second at 260 s   | n/a               | 31.6        | 2.6  | 22.5         |
| 9                    | 0.5               | 0.6         | 2.6  | 0.5          |
| 10                   | 36.5              | 31.6        | 2.6  | 22.5         |
| 11                   | 38.5              | 42.6        | 2.7  | 4.0          |
| 0, 30 pipelines      | 1.5               | 0.6         | 3.3  | 0.5          |
| 4, 30 pipelines      | 106.1             | 31.6        | 32.8 | 22.5         |

- Rows 1 to 6 and 10, second dashboard: the page remembers, so it reads at once, before the run, and finds the run at the
  next read 30 s later (31.6 s, or 22.5 s for a run 40 s in). The ticket measured up to about 80 s there.
- Row 8 at 120 s: the stream was held from 60 s on, so the page had not yet seen three held openings when the second
  dashboard opened (53.1 s). Opened at 260 s it has, and behaves as rows 1 to 6.
- Row 11: every stream gives its first message, so nothing is ever remembered; the silence limit opens a new one, whose
  first message names the run (about 40 s).
- 4, 30 pipelines: the fallback reads one pipeline a second, so the last of 30 waits up to 30 s more.
- HEL-2276's 75 s and 100 s columns were not repeated: they are inside the first dashboard's learning phase, which this
  change does not alter.

### 2. What follows the run (`probes/table2.jsonl`, `probes/busy.jsonl`)

The later run is a row inserted into `pipeline_runs`. "Overlap" is a run that started earlier and fails after the
success. First dashboard: run at 5 s (row 8: at 100 s). Second dashboard: opened at 120 s (row 8: 260 s), run 1 s later.

| Follows   | First: 0 | 1    | 6    | 8    | Second: 0 | 1    | 6    | 8    |
| --------- | -------- | ---- | ---- | ---- | --------- | ---- | ---- | ---- |
| nothing   | 0.5      | 75.5 | 75.6 | 55.5 | 0.5       | 31.5 | 31.5 | 31.5 |
| failed    | 0.5      | 75.5 | 76.0 | 41.0 | 0.5       | 31.5 | 31.5 | 31.5 |
| dry run   | 0.5      | 75.5 | 75.1 | 41.0 | 0.5       | 31.5 | 31.5 | 31.5 |
| running   | 0.5      | 76.1 | 76.1 | 41.0 | 0.5       | 31.5 | 31.5 | 31.5 |
| overlap   | 0.5      | 76.0 | 76.0 | 40.5 | 0.5       | 31.5 | 31.5 | 31.5 |

A pipeline that runs every 60 s and is busy for 50, ten runs (10 minutes):

| Row | First dashboard                                   | Second dashboard     |
| --- | ------------------------------------------------- | -------------------- |
| 0   | all ten in 0.5                                    | all ten in 0.5       |
| 1   | run 1 overtaken while learning, then 15.0 to 15.5 | all ten 31.5 to 32.0 |
| 6   | run 1 overtaken while learning, then 15.0         | all ten 31.5 to 31.6 |
| 8   | run 1 39.5, then 9.5 to 10.0                      | all ten 31.5         |

"Run 1 overtaken": it ended at about 5 s, the page starts reading at about 76 s, by which time run 2 has ended, so the
card goes to run 2's rows without showing run 1's.

### 3. Requests in five minutes (`probes/table3.jsonl`)

One dashboard, one run at 5 s, the `online` event twice (0.5 s apart) at 150 s. "Before" is `frontend/src` at
`7e0506f5b` against the same backend.

| Row | Before | After | Difference                                                                                 |
| --- | ------ | ----- | ------------------------------------------------------------------------------------------ |
| 0   | 17     | 17    | none, route by route; `online` adds nothing                                                |
| 1   | 30     | 31    | run streams 8 to 7 (one of the 7 is from `online`); joint reads 1 to 3; latest reads 8 = 8 |

- `online` while remembered: one extra stream request for the two events. Once per event and per connection at most, and
  never within 5 s of the last opening.
- The repeat (design D7) costs one joint read, and the card reads it carries, per success found without a stream.

## Rows stored late on the normal stream

The server publishes a run's event after all its writes, rows included (`publishTerminalAfter`). The page, having told a
success from the stream's first message after 2 s, tells it again when that event comes (`stored-late/`, first case).

One gap remains and is not fixed here: if the rows are stored more than 2 s late AND the stream is down at the moment the
event is published, the event is lost and the next first message names a run the page already knows, so the cards keep
their old rows until the next run or a reload (`stored-late/`, second case).

Also not covered without a stream: storing that takes longer than the next read (about 30 s, or sooner when the user leaves
the dashboard and returns, which reads at once: seen once in the final review's 40 random histories), and a stream that comes
back after a success was found from a read and after its event was published.

## The refresh button (`button/`)

Forced: the request that carries the pipeline summary is held until the button has focus, or a press is on it. Five
repeats each, before (no key) and after (`probe.spec.ts.txt`, `probe-before.txt`, `probe-after.txt`).

| Step                                          | Before                        | After    |
| --------------------------------------------- | ----------------------------- | -------- |
| focus, text arrives, Enter                    | 0 of 5 (focus on `BODY`)      | 5 of 5   |
| mouse down, text arrives, mouse up            | 0 of 5                        | 5 of 5   |
| touch start, text arrives, touch end          | 5 of 5                        | 5 of 5   |
| text arrives, then tap                        | 5 of 5                        | 5 of 5   |
| element found before the swap still has a box | 0 of 5 (`boundingBox` = null) | 5 of 5   |

So the keyboard and a mouse press were affected; a touch tap across the swap was not lost. The last row is what
`hel1738:162` hit: it asks for the button's box right after a tap, while the text may be arriving.

## `hel2269` "twenty pipelines"

One local worker, three repeats (`e2e/hel2269-twenty-before.txt`, `-after.txt`): 17.4, 12.0, 11.9 s before; 10.9, 10.0,
10.8 s after. Seeding goes 4 at a time and runs 3 at a time: a user may have only 3 runs under way
(`PIPELINE_RUN_MAX_CONCURRENT`), so the planned 4 was refused with `429`. The 30 s limit is unchanged. On CI the page
load up to the first card was the largest part (11.1 s of about 29 s) and is not changed by this.

## Test cost

No new browser test. New jest cases only; one new backend spec (real database, 8 cases).
