## Evaluation Report — EVAL_CYCLES=3 (evaluation-9.md)

Reviewed commit: 8e30de34f15f467fba655a7aeb93c8a0bbb5e35b. Judged: the change since 947a9058c (the late first look, and acceptance at the whole first message). The rest stands as reviewed in evaluations 1 to 8.
E = `/home/matt/Development/helio/.concertino/runs/HEL-2276/evidence/.concertino/scratch/HEL-2276/e9/`.

**Read this first: the fallback can still lose a run, in a rarer case.** Behind a proxy that holds the stream, a success that is followed by a failed or a dry run before the page's next look never reaches the cards. It is known behaviour of the
fallback, not caused by this change, and it needs two things at once. I don't block on it; the owner should know. Details under "A further fault".

### Phase 1: Spec Review — PASS
- Two product files changed, as announced: `pipelineRunRecord.ts` (one condition) and `runEventStream.ts` (acceptance and its limit). D8 and the spec describe both.
- One sentence of the new scenario promises more than the code does: "cards update also for a run that ended before the first such check". See the suggestions.

### Phase 2: Code Review — PASS
**Both changes are right.**
- Late first look: the page can't know whether its cards have that run, so it tells them; at most one refresh too many for each pipeline when a fallback begins.
- Acceptance: only a whole `latest-runs` counts. Bytes and comments before it don't restart the 25 s; after it every byte restarts the 40 s, also the chunk that completed the message.

**Tests:** 185 of 185 in the fan-out and joint-read files, three times. Five faults, each noticed:

| Fault | Test that turns red |
| --- | --- |
| the reviewer's: a late first look is silent | tells of a run that ended before the fallback's first read |
| every first look is news | an older server ... reads latest runs at once (404 and 405) |
| a comment restarts the limit | is not satisfied by single bytes that never complete a message |
| no silence limit after the first message | opens again after 40 s without a byte (and 2 more) |
| never accepted at `latest-runs` | 14 tests |

**Every path where a run is adopted silently, a count is reset, or no timer runs** (read; the doubtful ones probed, `E/evalPaths.test.ts.txt`, `E/evalBack.test.ts.txt`)

| Path | Judgement |
| --- | --- |
| Snapshot, first sight, run older than the watching | Right: the cards read their rows after it. A snapshot that travels slowly only makes the page refresh once too often |
| A run already known | Right: known means adopted by the rule above, or told. A run dropped before it was told is not known |
| `runs/latest` within 3 s of watching began | Silent. A run that ends in those 3 s is missed. Only with an old server during a rollout, or for a pipeline added while the fallback already runs. Seconds long, so very unlikely |
| `runs/latest` names a failed, dry, queued or running run | It hides a success before it: the further fault |
| Leaving with a run untold, and coming back behind the proxy | Told (probed) |
| Failure count reset by acceptance | Only at a whole first message. A stream cut again and again right after it keeps updating through its snapshots (probed) |
| Failure count reset by a changed set of pipelines | The count starts again, a running fallback goes on. Only leaving every pipeline stops it: the known wait on each dashboard |
| Refused with 429 | No failure is counted, the words show, a running fallback goes on: known |
| No timer | None found: opening 25 s, message 25 s, then 40 s of silence; each ends in a retry |

### A further fault: a success hidden behind a failed or dry run (`reconcile`)
`runs/latest` names one run, the newest. If a run succeeds and a failed or dry one follows before the page's next look, the page sees only the second, and the cards are not told about the new rows. No words show.

| My cell: stream body held, 1 pipeline, a run 5 s after opening, a dry run right after it | New row on the card |
| --- | --- |
| this branch | **never** (watched for 200 s, 5 reads of `runs/latest`) |
| this branch, nothing held | 0.6 s |

- *Who:* only users for whom the stream never works: behind such a proxy. For everyone else the stream's first message names the success as well, so it is told as soon as a stream works again (probed).
- *When:* the second run must come within about 80 s of opening a dashboard, or within the 30 s between two looks after that. In practice: somebody runs a pipeline and then makes a dry run, or a pipeline that fails now and then.
- *Cost:* old rows without a word until the next successful run or a reload. A pipeline that runs often heals in seconds to minutes; one that runs by hand stays old.
- *Likelihood:* low. It is clearly rarer than the fault just fixed, which hit EVERY single run in the first 80 s.
- *A pipeline that is nearly always running* has a milder form: a look that meets a running run tells nothing. It is told at a later look that meets a finished one.
- *Cheapest repair:* in the fallback, let an unknown failed or dry run refresh the cards too (one word in `reconcile`, `E/option.patch`; tried: my two cases are told, 439 of 440 tests stay green). It is not free: it goes against the rule "a failed run does not
  trigger a refetch" for these users, and the one red test would have to change. The clean repair is a server answer that also names the newest success. Neither is asked for here.

### Phase 3: measured again — PASS
Three cells of the table and one more, with `matrix.mjs` on this commit (`E/matrix.txt`):

| Cell (branch, 1 pipeline) | Table | Mine |
| --- | --- | --- |
| nothing held, run at 40 s | 0.5 | 0.5 |
| one byte every 10 s, run at 5 s | 75.5 | 76.5 |
| whole answer held, run at 75 s | 5.5 | 5.5 |
| full 16 KB blocks only, run at 5 s | 75.5 | 75.5 |

Gate records on this commit, read: lint, typecheck, format, test-rules exit 0; `affected-jest` 162 passed; `e2e-hel2269` 3 passed. No full suite.

### Overall: PASS

### Non-blocking Suggestions (notes only)
- Correct the sentence in `specs/panel-run-refresh/spec.md` ("cards update also for a run that ended before the first such check"): add "unless a failed or dry run followed it before the check; then with the next successful run, or when a stream works again". Say the same in `measurements.md`: "no cell is
  never" holds because each cell has one run only.
- If the owner wants it repaired, a small follow-up with the server's answer is the right size.
