## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed at 711003588eb0b1b80f36db9264d424f6a5bc548b, against base 1ca8d3fcd2171c60f0629a7d2b13ef58d5bf698f (resolved live).

### What I verified (with evidence)

**Acceptance criteria** (read from Linear; `ticket.md` matches it)

| Criterion | Result |
| --- | --- |
| A plain `sbt` in `backend/` has a cap set in the repo, with a measurement for compile and suite | Met. My own plain start printed `6442450944`. `backend/.sbtopts` names `backend/.sbt-heap.flags`. Design D2 has the figures; they match `compile-measurements.txt`, `real-sbt-heap.txt` and `full-suite-memory.txt`. |
| A one-off override works and is documented | Met. My own `sbt -J-Xmx3g` printed `3221225472`. `JAVA_TOOL_OPTIONS` is held by `SbtHeapCapSpec` and shown with a real sbt in `real-sbt-heap.txt`. |
| The three documents are true | Met. The CI cell matches `ci.yml`, `e2e-backend.sh` (2g) and `docker-sbt-update.sh` (4g). `MaxRAMPercentage=50` leaves the heap at 6 GB (my probe). `docs/cloud-dev-setup.md` says nothing that is now false. |
| The webhook spec no longer fails on a slow database | **Partly met.** Done for the three cases the owner named. "5,000 chunked bytes" can still fail. See below. |

**Must-nots**
- CI and image build: no workflow, Dockerfile or script changed. The before and after matrix differ in two rows only, both the desktop runner without a working option. `.dockerignore` does not exclude the flags file, and `COPY backend/` brings both files.
- `CLAUDE.md`: one line added, one removed, the sbt heap row and nothing else.
- The webhook test is not weaker elsewhere: `mayClose` is false by default and true only for the three entries of `closable`. For the others an empty answer or a reset still fails. If any byte arrives, it is judged as an answer. A timeout is not taken for a close. In a closed case the route's own response goes through the same checks: 400, text, `no-store`, marker, log, rows.

**The tests can fail.** I read the committed mutations in full for the cause of each failure:
- stored: `1 was not equal to 0`, also when only the held cases run
- repeated in the answer: the marker check (line 130), the three closed cases included
- logged: `Vector("unreadable body Qx7marker") was not empty`
- 500 and 408: fail at the status line
- lock removed: `the lock no longer holds the route up`
- fourth case held: `Connection reset`
- Red run before the change: the three held cases fail with `Connection reset`.

**Gate**
- The backend suite's log: `/home/matt/Development/helio/.concertino/runs/HEL-2337/gate-logs/backend-test-1798719679144-704707.log`. Its checksum equals the one in the event. 17,126 passed, 0 failed, 27 canceled, 1,612 suites, 0 aborted, `exit status: 0`.
- `git diff eb2a77f72 HEAD -- backend` is empty, so it covers this code.
- Not done: the recorded-gate spot check. It would have run the full suite again, which this run's limits forbid.
- Instead I ran the two changed specs, with the plain cap: 18 passed, 0 failed. Output: `/home/matt/Development/helio/.concertino/runs/HEL-2337/evidence/.concertino/scratch/HEL-2337/skeptic-final/specs.txt`
- Prettier on the three documents and strict OpenSpec validation pass.

**The shortened evidence files.** I compared each with its complete file by script:
- The three checksums match the ones named in the files.
- Every kept line is in the complete file, unchanged and in the same order.
- Every removed line is a server log line or directly follows one as its continuation (0 exceptions in 3 files).
- No test result, failure reason, patch, heading or exit line was removed. Nothing the evidence needs is lost.

### The parked fourth case

Stated honestly. `ticket.md` (under "Open question for the owner"), `proposal.md`, design D5 and the spec's own comment say that the case stays strict and can still fail on a slow database. None claims an answer from the owner. The strict case is the behaviour before this change, so nothing is worse.

### Verdict: CONFIRM

### Non-blocking notes

1. The PR text does not exist yet. It must say that criterion 4 is only partly met and that the question about "5,000 chunked bytes" is open. The closing report must not record the criterion as met.
2. `evidence/mutations-webhook.txt` starts the "stored" mutation three times. The first two did not compile (exit 1, no test ran) and prove nothing; the third and the held-only run do.
3. The complete test output is only on this computer, in the run folder. The committed files are enough without it.
