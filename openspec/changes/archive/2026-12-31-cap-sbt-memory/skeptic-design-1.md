## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at 1ca8d3fcd2171c60f0629a7d2b13ef58d5bf698f, artifacts uncommitted.

### What I verified (with evidence)

- **D1, the mechanism: sound.** My own probe with the real runners, a copy of the option files and the lane's stand-in `java` (`MaxHeapSize` as the JVM reports it):

  | Start | sbt-extras (desktop) | official 2.1.3 and 2.0.9, `--server` |
  | --- | --- | --- |
  | plain | 6 GB (config file) | **1 GB** (command line) |
  | `-J-Xmx3g` / `-J-Xmx8g` | 3 GB (3g tried) | 8 GB (8g tried) |
  | `JAVA_TOOL_OPTIONS=-Xmx5g` | 5 GB | 5 GB |
  | `SBT_OPTS=-Xmx3g` | not tried | **3 GB, it works** |
  | `SBT_OPTS=-J-Xmx3g` | ignored (lane's matrix) | **JVM does not start: `Unrecognized option: -J-Xmx3g`** |

  With the flags file missing, the JVM stops and names the file, as the design says.
- **D3, CI and image rows:** identical in the before and prototype files. `ci-sbt.sh` and `e2e-backend.sh` both pass `--server`, as the matrix does. The Dockerfile's `update` step runs before `COPY backend/`. Neither `.dockerignore` nor `.gitignore` excludes the new file.
- **D2, measurements:** the 6 GB and 4 GB figures match the evidence. The 3 GB sentence does not (request 3).
- **D6, `CLAUDE.md`:** the "Old" row is the exact line in the file, and old and new have the same length (263). The content of the new row is wrong for some setups (request 2).
- **D5, the webhook spec:** I ran a temporary probe in a scratch copy of the backend (removed afterwards), with the lock the design proposes and a wrapper that records the route result. One test ran and passed; two rounds, seven cases, held 0 ms and 1500 ms.
  - Output: `/home/matt/Development/helio/.concertino/runs/HEL-2337/evidence/.concertino/scratch/HEL-2337/skeptic-probe/probe-lines.txt`
  - Probe source: `/home/matt/Development/helio/.concertino/runs/HEL-2337/evidence/.concertino/scratch/HEL-2337/skeptic-probe/probe-spec.scala.txt`

  | Case, lock held 1500 ms | Client sees (both rounds) | Route result |
  | --- | --- | --- |
  | 4,096 / 4,097 / 1 MB declared | 400 after about 1500 ms | `Complete(400)`, no-store |
  | **5,000 chunked bytes** | **Connection reset after 185 / 193 ms** | `Complete(400)`, no-store |
  | declared cut off, chunked cut off, chunked badly framed | Connection reset after about 200 ms | `Complete(400)`, no-store |

  With no hold, all seven answer 400. In every reset the route was reached exactly once and was not finished when the client had its outcome.

### Stated selection criterion

"The JVM reads a `-XX:Flags` file before `JAVA_TOOL_OPTIONS` and the command line, so any `-Xmx`, wherever it comes from, wins. Alternatives, each rejected by the matrix or the runner's source"

For the value: "So 6 GB is the smallest whole step with room to grow, and equals CI's own compile value."

### Verdict: REFUTE

The cap mechanism stands. The webhook plan does not meet its acceptance criterion, and some documentation and evidence text would be untrue.

### Change Requests

1. **A fourth case closes without an answer when the database is slow; the plan does not know it.** "5,000 chunked bytes" (complete, well framed, too long, no half-close) gets a connection reset with zero bytes, reproduced in both rounds. HEL-2326's `d6-probe.txt` already shows the same (`halfClose=false answerHeld=1500ms Transfer-Encoding: chunked -> Connection reset`).
   - D5 says the other cases "keep the present strict reading, in which a reset is a failure". So after this change the spec still fails when the database is slow, against the ticket's "no longer fails when the database is slow".
   - The owner's yes covers exactly three cases, so the lane may not add this one itself. Take it to the owner with the probe: accept the closed connection there too, or leave the case strict and say plainly in the ticket and the PR that this flake remains. It also widens what the owner was told: a complete, correctly framed request gets no answer either, not only "a cut-off or garbled" one.
   - Correct D5's stated cause as well: a reset does not need the client's side to end or the framing to break; an over-long chunked body is enough. Record the owner's answer in `ticket.md` before execution.

2. **The spec delta and the documentation claim a 6 GB default and a dead `SBT_OPTS` for every runner; that is true only for sbt-extras.** `docs/cloud-dev-setup.md` tells developers to install the official runner (1.10.7). The official versions I tested (2.0.9 and 2.1.3) give a plain start 1 GB and do use `SBT_OPTS`. I did not test 1.10.7; test it or say it is untested.
   - `specs/local-dev-resource-caps/spec.md`: "A plain `sbt` started in `backend/` SHALL run with a maximum heap of 6 GB" and its first scenario are false there. State the runner, or state the rule as: 6 GB unless the runner sets its own smaller default.
   - `CLAUDE.md` new row: "6g, whether or not `CI` is set" is false for the CI `security` job (1 GB) and contradicts the row's own CI cell. "`SBT_OPTS` has no effect in `backend/`" is false with the official runner. Reword within that one row. The CI cell also leaves out `security` (1 GB) and e2e (2 GB); name them or point to `CONTRIBUTING.md`.
   - `CONTRIBUTING.md` and `MISTAKES.md`: also say that `SBT_OPTS=-J-Xmx3g`, the form documented today, stops the official runner's JVM from starting (`Unrecognized option`); there the form is `SBT_OPTS=-Xmx3g`.

3. **The 3 GB measurement is misquoted.** D2 says "At 3 GB it spent 92 % of its time collecting", and `evidence/compile-measurements.txt` repeats "with 92 % of the time in GC". The 92.1 % is sbt's warning about one 10-second window (`measure/c3.sbt.txt`, line 348). The same evidence file gives a pause total of 30.5 s of 181 s, about 17 %. The run was also cut short by the desktop app's restart. Correct both places. "Smallest whole step" is unsupported too: 5 GB was not measured, and 4 GB finished in 136 s against 133 s. Give the real reason (about 5.4 GB used at 6 GB; 4 GB filled the heap with 2 full collections).

4. **D5's check of the route result is too loose and not decided.** It accepts "a 400 or a rejection/failure of a broken entity".
   - A failed route is a 500 with an ERROR stack trace, the very fault HEL-2271's hand-read body prevents (comment in `WebhookTokenRoutes.scala`). The constraints say the test must fail on any answer other than 400.
   - The probe settles the open point: the result was `Complete(400)` with `no-store` in all three cases, in both rounds. Demand exactly that; drop the rejection/failure branch and the "recorded before this is fixed" deferral.
   - For a closed case, apply the same checks to the route's own response as to a received one: 400, the refusal text, `no-store`, and no marker in head or body. The design now checks only the status, so "repeated in the answer" in a closed case is seen by nothing, although task 3.3 requires that mutation to be red there.

5. **The full-suite number has no way into the plan.** The ticket asks that the plan give the value "with a measurement of what the compile and the full suite need". D2 only assumes the suite needs less, and task 3.4 writes the number to an evidence file. Have task 3.4 also write the result into D2 and say what happens if the sbt JVM comes near 6 GB. Measuring late is fine, since only one suite may run.

### Non-blocking notes

- The lock-held tests accept either outcome, so they would pass quietly if the lock stopped slowing the route. Asserting that the route result was not complete when the client had its outcome (`doneAtOutcome=false` in the probe) keeps "made certain" true without demanding a close.
- `-J-XX:MaxRAMPercentage=50` loses to the flags file (still 6 GB). "Any `-Xmx` wins" is right; the spec's "Any maximum heap given for one run" is wider than that. One line in `CONTRIBUTING.md` is enough.
- Task 1.4's matrix should gain two official-runner rows without CI options: a plain start and `SBT_OPTS=-Xmx3g`.
