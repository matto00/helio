## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed at `9ff15ef03efd189878d8080cac13f7b81b437b6a` against live base `abf61b1fd`. I ran no backend suite and no app: one full suite on this code was
still running (started by the orchestrator). My verdict covers the change and does not replace a green suite.

### What I verified (with evidence)

- **Second dashboard does not wait again.** Read `runEventStream.ts` and `streamHeldMemory.ts` whole. Count and memory belong to the page, new connections start `failing` while remembered,
  and reads start at once. `probes/table1.jsonl`: second dashboard 31.6 s / 22.5 s for rows 1 to 6 and 10 (75.5 to 76.1 s on the first dashboard in rows 1 to 6), 2.6 to 2.7 s on return.
- **Wrongly remembering.** Walked every ending: a quick loss, 401, 404, 5xx, HTML, offline and over 60 s (sleep) set the count to 0; 429 and leaving within 10 s leave it. Each opening is judged once
  (`openedAt` is cleared). Connections opened together count once, also when a switch closes several in the same millisecond. An outage of about 80 s with hanging connections is remembered, and
  the next opening that works clears it.
- **Wrongly forgetting or staying stuck.** `accept` is the only way back besides sign-out. Tries go on every 30 to 36 s after the last ended, and on `online`. Switching dashboards does not push a waiting try further off. A
  dashboard left and returned to within the settling wait reports again. Sign-out judges nothing and clears the memory.
- **No finished run is missed in the fallback: my own simulation** (`evidence/skeptic-final/fuzz.test.ts.txt`, `fuzz.txt`; the page's real code, 40 random 15-minute histories per case, two pipelines, up to three
  overlapping runs, succeeded / failed / dry / running, random switching and returning). Every success, or a newer one, was shown within 35 s, both with an older server's `404` and with a remembered held stream.
  The control with the old answer (newest run only) misses successes, so the check can fail. Rows stored up to 24 s late: one miss, note 1.
- **Server.** `finishedRuns` is read only after the unchanged `findByIdShared`; stranger and unknown pipeline get the same `404`. Same query as the stream, so nobody learns more. Old fields unchanged; an older page ignores
  the new one, and a newer page takes the old path when it is absent. `helio-mcp` does not use the route. Schema, api-contract skill, shared fixture (both sides) and spec agree with the code.
- **Working stream, same requests.** `table3.jsonl`: 17 and 17, route by route equal. In the code every new branch depends on `learned`, or on a connection that is already failing.
- **Refresh button.** One key in all three forms; red without it (`red-run/button-red.txt`, `mutations/m1-no-key.txt`). Looked at the phone screenshots in light and dark: focus ring kept, layout normal. No other visual change.
- **hel2269.** Seeding and runs are grouped; assertions and the 30 s limit are unchanged.
- **Red before fix:** backend 8 of 8 failed, held-back 11, latest-runs 8, button 1.
- **Gates, run by me on this commit, exit 0:** lint `gate-logs/lint-1798633484972-1352103.log`; format `format-1798633542413-1735971.log`; build `build-1798633546290-1763903.log`; test `test-1798633858043-3670388.log`
  (frontend 14623 passed, 1465 suites). None was `REUSED`, so no spot check. `openspec validate --strict` and `check-test-rules` pass.
- **Backend:** the earlier full run (before main was merged) had 2 failures, both in `WideRowRunSameHashSpec`, which this diff does not touch and main has since rewritten. A green run on this commit is still required before the push.

### Verdict: CONFIRM

### Non-blocking notes

1. **The "once more" can come too early.** Leaving and reopening a dashboard clears `readAt`, so the repeat (design D7) comes at the return and not 30 s later. If the rows were not stored yet, the cards stay old until the next run or a reload.
   Seen once in 40 histories (`evidence/skeptic-final/trace.txt`: success recorded at 522 s, told at 543 s, reopened and told again at 545 s, rows stored at 546 s). It needs the fallback, rows stored many
   seconds late and a return in that window, and before this change there was no repeat at all. Repeating only when the first telling is some 20 s old would close most of it. Add it to the list of uncovered cases in `measurements.md`.
2. `waitMs()` has no upper bound: a computer clock set back puts the next stream try off by that much (reads go on, and `online` still tries).
3. An opening under way when `online` fires is left to run out (up to 25 s) on the old network.
4. A proxy that answers slowly with something other than `504` is never remembered, as the design says; the wait of up to about 78 s returns there on each dashboard.
