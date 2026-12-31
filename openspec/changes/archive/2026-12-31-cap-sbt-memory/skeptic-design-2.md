## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at 1ca8d3fcd2171c60f0629a7d2b13ef58d5bf698f, artifacts uncommitted.

### What I verified (with evidence)

- **`ticket.md` against Linear:** the description is the ticket's own text. The added part is under its own heading, "Rulings after filing", and changes no criterion.
- **Runner matrix:** I ran `matrix.sh` again on the unchanged backend; its output is identical to `evidence/heap-matrix-before.txt`. The before and prototype files differ in exactly two rows, both sbt-extras without a working option (16 GB to 6 GB). Every CI and image row is the same.
- **A gap in the matrix that I closed myself.** The matrix always passes `--server` to the official runner. A developer types plain `sbt`, and for this build (sbt 2.0.9) the official runner then uses the thin client. `ci.yml` (HEL-1273) even says `-J-Xmx3g` through that client once had no effect on the CI runner. With no server running, 1.10.7 and 2.1.3 both pass the options on, with the planned option files:

  | Through the thin client | Heap of the server JVM |
  | --- | --- |
  | plain | 1 GB |
  | `-J-Xmx8g` | 8 GB |
  | `SBT_OPTS=-Xmx3g` | 3 GB |
  | `JAVA_TOOL_OPTIONS=-Xmx5g` | 5 GB |

  So the plan's claims hold there too. The stand-in `java` started no real sbt. Output: `/home/matt/Development/helio/.concertino/runs/HEL-2337/evidence/.concertino/scratch/HEL-2337/skeptic2/log.txt`
- **`CLAUDE.md` row:** the old row is the exact line in the file, the new one has the same column positions, and Prettier leaves a copy with the new row unchanged. Its content is now true for each runner.
- **D2:** the figures match `evidence/compile-measurements.txt`.
- **D5:** matches the present spec, `RootLogCapture` and `WebhookSigningFixture`, and the round 1 probe (route result `Complete(400)` with `no-store` in every reset).
- **Spec delta:** `openspec validate --strict` passes, and it contradicts no existing requirement of `local-dev-resource-caps`.

### Stated selection criterion

"The JVM reads a `-XX:Flags` file before `JAVA_TOOL_OPTIONS` and the command line, so any `-Xmx`, wherever it comes from, wins. Alternatives, each rejected by the matrix or the runner's source"

For the value: "The reason for 6: the compile uses about 5.4 GB when it can, 4 GB leaves nothing to grow into, and CI's `backend-compile` job has 6 GB for the same work."

### Prior change requests

- skeptic-design-1.md #1: "**A fourth case closes without an answer when the database is slow; the plan does not know it.** "5,000 chunked bytes" (complete, well framed, too long, no half-close) gets a connection reset with zero bytes, reproduced in both rounds. HEL-2326's `d6-probe.txt` already shows the same (`halfClose=false answerHeld=1500ms Transfer-Encoding: chunked -> Connection reset`)." — RESOLVED (D5 names the case and the fault)
  - "D5 says the other cases "keep the present strict reading, in which a reset is a failure". So after this change the spec still fails when the database is slow, against the ticket's "no longer fails when the database is slow"." — RESOLVED as a design fault: the plan now says plainly that this flake remains (`ticket.md`, proposal, D5, C1). The criterion itself stays only partly met until the owner answers.
  - "The owner's yes covers exactly three cases, so the lane may not add this one itself. Take it to the owner with the probe: accept the closed connection there too, or leave the case strict and say plainly in the ticket and the PR that this flake remains. It also widens what the owner was told: a complete, correctly framed request gets no answer either, not only "a cut-off or garbled" one." — RESOLVED (the lane does not add the case; the question is written in `ticket.md` and `workflow-state.md`, says the request is complete and well framed, and is marked open. No owner answer is claimed, and I found none in the event log.)
  - "Correct D5's stated cause as well: a reset does not need the client's side to end or the framing to break; an over-long chunked body is enough." — RESOLVED (D5, "Cause")
  - "Record the owner's answer in `ticket.md` before execution." — RESOLVED, as no longer needed before execution. Its purpose was that nothing is built on a permission the owner did not give. The plan builds only what is allowed, and a later yes adds one case to a list. The answer is still needed before the criterion can be called met (note 1).
- skeptic-design-1.md #2: "**The spec delta and the documentation claim a 6 GB default and a dead `SBT_OPTS` for every runner; that is true only for sbt-extras.** `docs/cloud-dev-setup.md` tells developers to install the official runner (1.10.7). The official versions I tested (2.0.9 and 2.1.3) give a plain start 1 GB and do use `SBT_OPTS`. I did not test 1.10.7; test it or say it is untested." — RESOLVED (1.10.7 is in the matrix)
  - "`specs/local-dev-resource-caps/spec.md`: "A plain `sbt` started in `backend/` SHALL run with a maximum heap of 6 GB" and its first scenario are false there. State the runner, or state the rule as: 6 GB unless the runner sets its own smaller default." — RESOLVED (spec delta, first requirement and two scenarios)
  - "`CLAUDE.md` new row: "6g, whether or not `CI` is set" is false for the CI `security` job (1 GB) and contradicts the row's own CI cell. "`SBT_OPTS` has no effect in `backend/`" is false with the official runner. Reword within that one row. The CI cell also leaves out `security` (1 GB) and e2e (2 GB); name them or point to `CONTRIBUTING.md`." — RESOLVED (D6, new row)
  - "`CONTRIBUTING.md` and `MISTAKES.md`: also say that `SBT_OPTS=-J-Xmx3g`, the form documented today, stops the official runner's JVM from starting (`Unrecognized option`); there the form is `SBT_OPTS=-Xmx3g`." — RESOLVED (D6)
- skeptic-design-1.md #3: "**The 3 GB measurement is misquoted.** D2 says "At 3 GB it spent 92 % of its time collecting", and `evidence/compile-measurements.txt` repeats "with 92 % of the time in GC". The 92.1 % is sbt's warning about one 10-second window (`measure/c3.sbt.txt`, line 348). The same evidence file gives a pause total of 30.5 s of 181 s, about 17 %. The run was also cut short by the desktop app's restart. Correct both places. "Smallest whole step" is unsupported too: 5 GB was not measured, and 4 GB finished in 136 s against 133 s. Give the real reason (about 5.4 GB used at 6 GB; 4 GB filled the heap with 2 full collections)." — RESOLVED (all of it, in D2 and in the evidence file)
- skeptic-design-1.md #4: "**D5's check of the route result is too loose and not decided.** It accepts "a 400 or a rejection/failure of a broken entity"." — RESOLVED
  - "A failed route is a 500 with an ERROR stack trace, the very fault HEL-2271's hand-read body prevents (comment in `WebhookTokenRoutes.scala`). The constraints say the test must fail on any answer other than 400." — RESOLVED (D5: "A rejection or a failed future is a failure of the test.")
  - "The probe settles the open point: the result was `Complete(400)` with `no-store` in all three cases, in both rounds. Demand exactly that; drop the rejection/failure branch and the "recorded before this is fixed" deferral." — RESOLVED (D5; both are gone)
  - "For a closed case, apply the same checks to the route's own response as to a received one: 400, the refusal text, `no-store`, and no marker in head or body. The design now checks only the status, so "repeated in the answer" in a closed case is seen by nothing, although task 3.3 requires that mutation to be red there." — RESOLVED (D5 lists all four)
- skeptic-design-1.md #5: "**The full-suite number has no way into the plan.** The ticket asks that the plan give the value "with a measurement of what the compile and the full suite need". D2 only assumes the suite needs less, and task 3.4 writes the number to an evidence file. Have task 3.4 also write the result into D2 and say what happens if the sbt JVM comes near 6 GB. Measuring late is fine, since only one suite may run." — RESOLVED (D2 has a marked place, task 3.4 fills it, and more than 5 GB after a collection is an escalation)

### Criterion drift

The mechanism criterion is unchanged. The reason for the value changed from "smallest whole step with room to grow" to the measured use, what 4 GB did, and CI's own value. Refinement: it was asked for in round 1, the measurements support it, and the value is the same.

### The parked fourth case

Handled honestly. The plan does not widen the owner's yes, does not present the question as answered, and says in four places that the spec can still fail on a slow database. Going on with the strict case is safe, because it is the present behaviour.

### Verdict: CONFIRM

### Non-blocking notes

1. **Criterion 4 is only partly met until the owner answers.** The PR and the closing report must say so; the final gate should not record it as met. The question exists only in files so far, and there is no `escalation` event for it. `AGENT_MERGE` is true, so tell the driver plainly that a merge before the answer ships the flake knowingly.
2. **`CONTRIBUTING.md`: name the thin client.** With the official runner a plain `sbt` leaves a server running in the background, and that server keeps the heap it started with. An override then needs `sbt shutdown` first, or `--server`. One sentence covers it, and it qualifies "works with every runner".
3. **Spec delta, "One-off override":** "the next plain `sbt` has 6 GB again" is true for sbt-extras; with the official runner it is 1 GB. Say "is back at its default".
4. **Task 3.1 and D5's "one added test per case":** write "for each of the three named cases". A lock-held run of the fourth case would fail by design.
