## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed commit: 768925e23b82981921f0334b73b6e3805a7cd4ba (base 33b8fb18a, resolved live; `backend/src/main` does not
differ from origin/main). No UI change, so no server or browser was used.

My raw logs are in `/home/matt/Development/helio/.concertino/runs/HEL-2251/evidence/.concertino/scratch/HEL-2251/`.

### What I verified (with evidence)

**CI failures.** In both saved logs the first suite header is `ConverseRequestTimeoutSpec`, Pekko logs `Request timeout
encountered for request [POST /api/assistant-conversations Strict(2 bytes)]`, and the first example fails right after it
with `Unexpected character 'T'` (lines 1341-1343 and 1271-1273). It is the setup create, not the converse.

**My own runs** (two forks, CPU set `0`, G1, 4 processors, affinity confirmed on each fork, unless noted):

| Code | Runs | Result | Log |
| --- | --- | --- | --- |
| Base versions of the two test files | 2 | 2 red, with the CI signature (create timed out, 'T' parse error) | `skf-base-cpu0-1.log`, `-2.log` |
| Base versions, spec alone, CPUs `0-3` | 1 | 4/4 green | scratch `skf-base-warm.log` |
| This branch | 3 | 3 green, 154/154 each; the only request timeout logged is the expected `/ask` one | `skf-cpu0-1.log` to `-3.log` |
| This branch, my mutation, spec alone, CPUs `0-3` | 1 | 3 of 4 red | `skf-mut.log` |
| This branch after reverting everything, spec alone, CPUs `0-3` | 1 | 4/4 green | `skf-final.log` |

**My mutation** (`AssistantRouteGroup.scala`): converse gets the Pekko default instead of its own timeout, and `/ask` gets
the raise. This is not the mutation the executor and evaluator ran.
- ex1 red: `503 was not equal to 200`, logged on the converse, not the create.
- ex2 red: `4027 was not greater than or equal to 9500`.
- ex4 red: `200 was not equal to 503`. The earlier mutations left ex4 green, so this is the first evidence that it guards
  "the raise is converse-only" at the new scale.
- ex3 stays green. It has no elapsed bound and the custom 503 body is still sent, so that is expected.

Reverted with `git checkout HEAD --`; `git diff HEAD` is empty.

**Acceptance criteria**
1. Cause confirmed: met. The same request is red on the base files and green with this change under one CPU shape, and
   `probe-timings.txt` shows it falls when any request runs first. I checked the raw dump log for the H4/H5 claim: 7 dumps
   with `creating=true`, no BLOCKED thread, no stack frame in the Postgres driver or a socket read. The step from "one
   desktop CPU" to "4 CI vCPUs" is inference, and design.md says so.
2. Local red in CI's grouping, committed raw: met. `red-cpu0-run1.txt` is byte-identical to the runner's log, and I
   reproduced it twice.
3. Fixed where the cause is: met. No other suite runs first in that JVM; no production hang was found.
4. Repeated greens: met. 5/5 recorded, 16 instrumented, plus my 3.
5. Still fails on what it guards: met, by my mutation above and the committed `mutation4s-raise-removed.txt`.
6. No migration; both files are far under 400 lines: met.

**Would it have prevented the two CI failures?** Yes, for that failure. The request that timed out now runs on a binding
with a 20 s request-timeout, so a create over 2 s no longer fails. A later failure of a measured converse is a different
event; its margins are now 4 s.

**Gates:** `check:scala-quality` and `check:openspec` exit 0. I did not run the full suite; the harness has one consumer,
this spec.

### Disclosed limits, judged

- **One slow run unexplained (1507 / 1654 ms, 2 s scale):** acceptable. Both readings are under half of the new 4 s
  allowance, and the text says "not reproduced, cause unknown, not proven". Sixteen clean runs do not disprove a
  1-in-16 event, so that wording should stay.
- **No committed test goes red if the setup binding is dropped at 4 s:** acceptable. A timing assertion would be a new
  flake. The doc comments on `setupBinding` and `newConversation` state the rule, and the mutation is red at 2 s.
- **CI is the first real measurement:** true. The PR's backend (1) leg must be green before merge, and one green leg does
  not prove the flake is gone.

The rescale is not a hidden timeout raise: the spec tests an ordering, every dependent delay and bound moved with it, and
the setup fix stands without it.

### Verdict: CONFIRM

### Non-blocking notes
- design.md, "Not in that table": "so is one first pilot at `0-3`" should read "nor is" (the evaluator noted it too).
- `evaluation-2.md` and this report are untracked; commit them with the delivery.
- For triage, already in design.md: `ApiRoutesTree` constructs the route classes and formats on every request.
