## Skeptic Report — final gate (round 0, skeptic-final-2.md)

Reviewed: `0193a633f852e8b161546ce8faa3e754e64e84dd` against the live base `42e33142d50b849240c68813b30d62839fcf9ea0`.
It replaces `skeptic-final-1.md`, which went stale when `origin/main` came in with HEL-2258 and HEL-2330.

### What I verified (with evidence)

**The claim "no code of this ticket changed except through the merge" is true.** The added and removed lines in `backend`, `frontend`, `schemas`, `.claude`
and `docs` are identical (same SHA-256, 820 lines) for `1ca8d3fcd..d25589bf1` and `42e33142d..0193a633f`. The merge commit resolved nothing by hand
(`git show --remerge-diff`: only the earlier report file). Two files are touched on both sides: the contract skill and `GoogleSheetsReadMessageSpec`.

**Gates on this commit**
- Lint, format, test and build answered `REUSED`, exit status 0; the spot check ran `build` again: `SPOT-CHECK PASS build`.
- `merge2-affected.log`, written after the merge commit: 38 suites, 427 tests, 0 failed. It names the Google Sheets, live schedule and late refresh specs.
- `check:schemas` and `check:openspec` pass.
- The full backend suite was not run on this commit (driver's decision, CI runs it). The last full run is on `d82e49e5e`, before both merged tickets.

**Live schedules over Google Sheets: tested, not only read.** No spec covers this, so I wrote a throwaway spec in a detached worktree of this commit
(removed again). It submits runs with the `live` trigger through the real routes, driver and database, with Google as a local server. 4 cases passed:

| Google | 5 live runs store | Requests | Token refreshes |
| --- | --- | --- | --- |
| refuses the token (`401`), refresh fails too | the reconnect text, each time | 5 | 1 |
| busy (`429`) | the too-many-requests text, each time | 20 (4 per run) | not counted |
| failing (`503`) | the unavailable text, each time | 5 | not counted |
| disconnected through `DELETE` (`204`) | the not-connected text, each time | 0 | not counted |

A control run with a working Google succeeds. No run recorded a "too large" figure, so a busy or refused Google does not slow a live schedule as if the
source were too big. The results of the `401`, `429` and `503` runs hold no token, sheet name, column name or address. A refresh after the disconnect answers `422`.
`GoogleSheetsReadMessageSpec` and `LateSourceRefreshSpec` ran beside it: 23 tests, 0 failed. Output and source of the probe:
- `/home/matt/Development/helio/.concertino/runs/HEL-2331/evidence/.concertino/scratch/HEL-2331/sf2-live-probe.log`
- `/home/matt/Development/helio/.concertino/runs/HEL-2331/evidence/.concertino/scratch/HEL-2331/sf2-live-probe.scala.txt`

**Run failures, read.** `recordRows` wraps `executeRunFailure` after the text is chosen and hands its answer on. `SizeRefusals` skips busy refusals and
matches an explicit list that holds no Google Sheets text. A live run skips the rate limit; the 10-minute claim is in the database, so it holds there too.

**HEL-2330's refresh, read.** Only the save after a successful read changed. A failed read still goes through `SourceReadRefusal.connectorFailure`
(`503` with `Retry-After`, or `422`). A token refresh, a claim or a disconnect writes no source row, so none of them can cause the new `409`.

**Contract skill.** The combined text holds both sides. The live schedule entry and the "source edited while read" entry don't contradict the Sheets
entry: `409` is for a read that succeeded, the Sheets statuses are for reads that failed.

**Done when, on this commit**
1. *Busy Google:* `RestSignIn.sheetsText` and `GoogleSheetsMessages`; seen in runs, live runs and the direct reads.
2. *Disconnect:* `GoogleSheetsGrantService.disconnect` removes Helio's copy, then `GoogleTokenClient.revoke` asks Google with a 5 second limit; `200
   {"endedAtGoogle": false}` when not confirmed. The owner's answers are quoted in `ticket.md`.
3. *Refused reads:* `claimRefusalCheck`, one conditional `UPDATE` on the database clock; one refresh for five refused live runs.
4. *Tests against the fixture servers:* all three have them, and all ran on this commit.

**UI.** Not opened again. The merge changed no file under `features/settings` or `features/sources`; outside pipelines, panels and dashboards it changed
only an audit label and a session list. What I saw in round 1 stands.

**Fixtures.** No row created in a lasting database (the specs use their own throwaway one). No server started. Nothing reached Google.

### Verdict: CONFIRM

### Non-blocking notes

- An expired stored token with a failing token service is asked for again on every read, so up to every 5 seconds under a live schedule. The design
  leaves that refresh unlimited, and the ticket is about refused reads. It is worth knowing before the flag goes on.
- The pull request should say that ending the access also removes the consent of "Sign in with Google" for that Google account, and name the 10-minute
  window, as the driver ordered.
