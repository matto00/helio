## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at ed2e672f49a85d75f3cac3a9f0a1a1c326680413 (artifacts uncommitted). `prior-reports.sh`: `READY count=0`.
Probes were temporary files and one temporary product edit, all removed; `git status` afterwards shows only this change folder.
Raw output: `/home/matt/Development/helio/.concertino/runs/HEL-2326/evidence/skeptic-design-1/`.

### What I verified (with evidence)

| Item | Cause right? | Whose fault | Fix / mutation |
| --- | --- | --- | --- |
| D1 | Yes. CI: `List("p/b.csv", "p/a.csv")` against `List("p/a.csv", "p/b.csv")`, all else equal. `ObjectUnionRead.parse` walks `slots` by index, so rows keep name order | Test | Sound; sorting keeps duplicates |
| D2 | Yes, plausible and probed by 1.2. `watchTermination` sits on the source, so it ends when the last chunk is handed on | Test | Sound; see note 1 on sizes |
| D3 | Yes. CI stack is `ArrayList$Itr.checkForComodification` | Test | Sound; nobody else calls `RootLogCapture.lines` |
| D4 | Yes. `trySuccess` comes before `logged("deadline")` in `OAuthTokenClient.call`, while the status path logs first | Test | Sound |
| D5 | Yes | Test | Spec-wide check is not implementable as worded (CR5) |
| D6 | Plausible; the design makes it depend on the "complete 400 was in the buffer" probe, which is right | Test if the probe holds | Sound |
| D7 | Yes. `tlsCompleted.set` runs after `startHandshake` on the fake's thread | Test | Sound |
| D8 | Yes. The kill thread can win `aborted` before it records the abort | Test | The named fault does NOT turn the test red (CR3) |
| D9 | Reasonable; the ordinary control rose by a like amount | Test | Sound: twin at the same 0.5, and an extra map still adds 1.0 |
| D10 | Yes | Test | Order is right, one stated premise is false (CR4) |
| D11a | Mechanism incomplete | **Product, against the written spec** (CR1) | Test fix alone would hide it |
| D11b | **Cannot happen in this spec** (CR2) | n/a | Exemption and mutation have no basis |

**D11a probe** (jest, real page component, `probe-d11a.txt`; edit, duplicate step, Discard, with the saved preview answered at three moments):

```
PROBE before the edit: titles in draft=4 calls=[["pipe-1","s1"]] draftPreviewPosts=0
PROBE during the draft: titles in draft=4 calls=[["pipe-1","s1"],["pipe-1","s1"]] draftPreviewPosts=0
PROBE after Discard: titles in draft=4 calls=[["pipe-1","s1"]] draftPreviewPosts=0
```

**D11b probe** (`probe-d11b.txt`, the spec's own steps through the client evaluator; the last line is the positive control):

```
$duration_s / 60 | {"count":100} | ok | server steps: |
$duration_s / 60 | {} | ok | server steps: |
duration_s / 60 | {"count":100} | legacy | server steps: | c
```

CI logs of both recent hel1684 failures (run 52409215415 "add step", run 52509488369 "+ lane step") show one extra request each, and
both are `GET .../steps/:id/preview`. No `POST .../draft-preview` appears.

**D8 probe** (`probe-d8.txt`; the test's own loop, 10 times, each read watched 45 ms longer; m1 = the finish ignores a lost
compare-and-set, m2 = the timer aborts without the compare-and-set). The control (`probe-d8-control.txt`) shows m1 is a live mutation:

```
SKPROBE mutant=none reads=400 success=34 successAndAbort=0 failed=366 failedWithAbortNotYetRecorded=0
SKPROBE mutant=m1 reads=400 success=49 successAndAbort=0 failed=351 failedWithAbortNotYetRecorded=0
SKPROBE mutant=m2 reads=400 success=50 successAndAbort=0 failed=350 failedWithAbortNotYetRecorded=0
SKCONTROL none success=false aborts=1
SKCONTROL m1 success=true aborts=1
```

### Stated selection criterion

"Goals: remove each cause; keep or tighten every check. Non-goals: product edits, longer timeouts, retries."

### Verdict: REFUTE

### Change Requests

1. **D11a is a product deviation from the binding spec, and the design quotes the spec with the deciding words left out.**
   - `openspec/specs/pipeline-draft-mode-ui/spec.md:56` says Discard "SHALL send no request of its own". Its one exception is "A step
     preview that was never loaded **(its step was first opened while the draft existed)**". The scenario adds "and nothing else is sent".
     The design's quote drops the parenthesis.
   - Here step 1 was opened BEFORE the draft. The probe shows the second GET happens only when the first answer arrived DURING the
     draft, so the rows are already in `savedPreviews`. An answer still out at Discard is joined by `inFlightDedupe` and causes no
     second GET. "Never loaded" is therefore false in the only case that fails.
   - Cause: `usePipelineDraftPresentation.ts` fills `held` only when `hasDraft` turns true, so rows stored later are not held, and
     `useStepPreviewFetch` then ignores them on mount.
   - Required: correct D11(a), the cause text and the Planner Note ("Observation, not a fault"). Report this to the orchestrator as a
     product fault with the proof (AC5, task 1.12) before the test is edited, so the driver or owner can choose: a small product
     ticket, or an amended spec. User effect is small: one repeated read and a short reload of the rows.
   - Waiting for the saved rows before the first edit is a fair precondition for the test, but only once the fault is on record. The
     change must say that this late-answer case is no longer covered by the test.

2. **Remove D11(b): its cause cannot occur and its fix weakens the check.** filter, sort, compute with `$duration_s / 60` and limit are all
   evaluated in the browser. `buildDraftPreviewRequest` returns `null`, so this spec never sends `draft-preview`. Task 1.11 cannot
   reproduce it honestly. The click-time note and the "taken out" requests would add an exemption with no failure behind it, against C2.
   "A scheduler not disposed on Discard" cannot turn this test red either. Keep the strict `toEqual([])`, and name one mutation that
   does work here, for example dropping the `held` seed so that Discard refetches a loaded preview.

3. **D8: name a mutation that really turns "never both succeed and abort" red, and shape the test so it does.** Neither obvious
   product fault was caught in 400 reads. Reasons: `failOnClosed = true` turns a late abort into a failed read; only about 9% of reads
   succeed at all (34 of 400, so 3 or 4 per test run, and possibly none under load, which makes the success branch empty); and
   `task.cancel` hides an unconditional timer. The design must state the exact mutation, and how the test makes the success-at-the-deadline
   case happen and proves it did (a planted finish on each side of the deadline, for example with `failOnClosed = false`). It must also
   say how "past the timer thread's queue" is observed. `deadlines` is private, and a wrong abort then goes to the `kills` pool, which
   has no order, so passing the timer's queue is not enough.

4. **D10: "nothing else binds 127.0.0.2" is false.** `SqlConnectorRebindingSpec:43`, `SqlEgressSocketFactoriesSpec:85`,
   `SqlHostSeamCancelSpec:63`, `SqlHostSeamMysqlCancelSpec` and `SqlDriverErrorCancelSpec:58` use it, most with a kernel-chosen port. CI
   runs two test JVMs at once, and other lanes share this desktop. A port free on 127.0.0.1 can be held there on 127.0.0.2, so the
   collision becomes rarer but its cause stays. Either use a loopback address that only this spec's pair uses, or correct the premise and
   justify what remains. The test must keep an address other than 127.0.0.1.

5. **D5: define the "never-quoted" markers and make them differ early.**
   - The tests under "a reply that cannot be read at all" check what the console appender PRINTS. The raw log event does carry the
     reply text there, and `UnreadableReplyFilter` drops it at the appender only. A spec-wide capture of raw events that includes those
     markers would go red on correct code. State that they are outside the raw check, or that the spec-wide check runs through the
     appender's filters.
   - Those tests compare `Marker.take(8)`. Own markers with a shared start (`reply-only-...`) would not separate them. Require
     markers that differ within the first eight characters, or change that line without weakening it.
   - Say where the spec-wide capture lives: `during` takes a body, so a before-all/after-all form is needed, and its end must still fail
     the run.

### Non-blocking notes

- D2: give numbers. `tcp_wmem` max is 4 MB here, too near the present 4.5 MB body. The sibling non-reader tests use 250,000 fields.
- D10: `SqlConnectorRebindingSpec:43-44` has the identical fault (127.0.0.2 first, then the same port on 127.0.0.1). One shared pair helper
  would fix both, and is worth taking in this change or naming as a follow-up.
- D3: about 60 other specs read a plain `ListAppender` themselves. Out of scope, but worth one line in the PR.
- D6: reading by framing no longer looks at bytes after the end of the answer. If the marker check is to stay as wide, read on to the end
  and accept a reset only after a complete answer.
- D9: a planted heap shows a possible cause, not the one seen. Word the evidence that way.
- D7: a refusal followed by a second connection is not seen by "the serving ended" for the first one. The sentinel pattern of
  `AcceptRecordingListener` would cover it.
