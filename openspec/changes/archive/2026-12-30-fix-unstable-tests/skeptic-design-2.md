## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at ed2e672f49a85d75f3cac3a9f0a1a1c326680413 (artifacts uncommitted; design.md blob f9385f1a, tasks.md f1fe2ea9, proposal.md
4f3485e9). `prior-reports.sh`: `READY count=1`. One probe spec was added, run alone and removed; the tree is clean apart from this folder.
Evidence: `/home/matt/Development/helio/.concertino/runs/HEL-2326/evidence/skeptic-design-2/`.

### What I verified (with evidence)

- **The driver's three proofs.**
  - (1) Late leak: planned (C4, task 3.2). It holds for WebhookSigningSecretSpec and OutboundHeadersNotQuotedSpec, by reading: more than 1.3 s of
    fixed sleeps follow their last guarded call (`Thread.sleep(500)` twice and `sleep(1500)` in the first; four or more `sleep(300)` in the second).
    It FAILS for OAuthTokenClientSpec as designed (CR1, probed).
  - (2) R2: the fault planted in the read path is required (D9, 3.1). "Not noisier than the ratio" is not required (CR2).
  - (3) hel1684: D11 requires red on "a step preview or `draft-preview` that Discard itself triggers". The recorder and `toEqual([])` stay.
- **OAuth late-leak probe** (`probe-oauth-late.txt`, source `probe-oauth-late.scala.txt`): a copy of the spec with a spec-wide capture, a last
  test that settles 300 ms, and a line logged 1 s after EVERY call returned. Times are ms from the start of the spec:

```
SKPROBE call returned at=462            (the first of all calls)
SKPROBE logging test's call returned at=956
SKPROBE LAST read at=1262 lines=22 everyCallLeaks=0 echoLeaks=0
SKPROBE leak-line at=1970 SKLEAK ECHO
SKPROBE 1.5 s later echoLeaks=1         (positive control: the capture does see it)
```

- **D8, read against `SqlRowReader` and `SqlOpenConnection`.** After FINISHED the timer stays armed through `rs.close()`. The new test holds the
  close for 2.5 s, below the 10 s step limit, so correct code records no abort. With m2 the kill thread's `abort` runs and releases the
  latch, so the count is 1: red. The existing test "report a deadline, not a success ..." covers m1. Sound.
- **D9 helper.** `excessBelowHashedMap` takes the fraction, so 0.5 is possible; a map built over the names still adds at least 1.0.
- **D10.** 127.0.23.x is used nowhere in `backend/src/test` (0 hits; the same search finds 127.0.0.2 in 8 specs). A kernel-chosen port on
  127.0.0.1 excludes wildcard listeners, so binding it afterwards on 127.0.23.26 can only meet another user of that address.
- **D7.** The fake serves one connection at a time and takes them in arrival order, so a served sentinel proves the earlier ones are over; a
  sentinel that sends nothing sets no flag.
- **D5.** The three groups match the spec's tests and `UnreadableReplyFilter`, which `logback.xml` attaches to the console appenders only.
- **D11.** `held` is filled only when `hasDraft` turns true, and `runFetch` stores rows before it shows them, so waiting for the shown
  rows is a sufficient precondition. The Discard tests run on the desktop size only, where that table is on the page.
- **D1, D2, D3, D4, D6.** Causes and fixes match the code. D6 now reads to the end of the stream, so the marker check is as wide as before.

### Stated selection criterion

"Goals: remove each cause; keep or tighten every check. Non-goals: product edits, longer timeouts, retries."

### Prior change requests

- skeptic-design-1.md #1:
  > 1. **D11a is a product deviation from the binding spec, and the design quotes the spec with the deciding words left out.**
  >    - `openspec/specs/pipeline-draft-mode-ui/spec.md:56` says Discard "SHALL send no request of its own". Its one exception is "A step
  >      preview that was never loaded **(its step was first opened while the draft existed)**". The scenario adds "and nothing else is sent".
  >      The design's quote drops the parenthesis.
  >    - Here step 1 was opened BEFORE the draft. The probe shows the second GET happens only when the first answer arrived DURING the
  >      draft, so the rows are already in `savedPreviews`. An answer still out at Discard is joined by `inFlightDedupe` and causes no
  >      second GET. "Never loaded" is therefore false in the only case that fails.
  >    - Cause: `usePipelineDraftPresentation.ts` fills `held` only when `hasDraft` turns true, so rows stored later are not held, and
  >      `useStepPreviewFetch` then ignores them on mount.
  >    - Required: correct D11(a), the cause text and the Planner Note ("Observation, not a fault"). Report this to the orchestrator as a
  >      product fault with the proof (AC5, task 1.12) before the test is edited, so the driver or owner can choose: a small product
  >      ticket, or an amended spec. User effect is small: one repeated read and a short reload of the rows.
  >    - Waiting for the saved rows before the first edit is a fair precondition for the test, but only once the fault is on record. The
  >      change must say that this late-answer case is no longer covered by the test.
  - Spec quoted without the deciding words, false "never loaded": RESOLVED (D11 now calls it a PRODUCT fault and gives the exception in full).
  - Cause text: RESOLVED (D11: "it is stored but not held, and after Discard the page asks for it again").
  - Report before the test is edited: RESOLVED in the plan (D11 "edited only after the driver's answer", task 2.5; the Planner Note is gone). That
    the driver has been told is the orchestrator's claim; `events.jsonl` holds no record of it, and nothing here rests on it.
  - The change must say the late-answer case is not covered: RESOLVED (D11: "The change and the PR say ...").
- skeptic-design-1.md #2:
  > 2. **Remove D11(b): its cause cannot occur and its fix weakens the check.** filter, sort, compute with `$duration_s / 60` and limit are all
  >    evaluated in the browser. `buildDraftPreviewRequest` returns `null`, so this spec never sends `draft-preview`. Task 1.11 cannot
  >    reproduce it honestly. The click-time note and the "taken out" requests would add an exemption with no failure behind it, against C2.
  >    "A scheduler not disposed on Discard" cannot turn this test red either. Keep the strict `toEqual([])`, and name one mutation that
  >    does work here, for example dropping the `held` seed so that Discard refetches a loaded preview.
  - Remove (b), its click-time note and its exemption: RESOLVED (gone from D11 and task 1.11; "strict `toEqual([])` stay exactly as they are").
  - Name a mutation that works: RESOLVED ("dropping the held rows").
- skeptic-design-1.md #3:
  > 3. **D8: name a mutation that really turns "never both succeed and abort" red, and shape the test so it does.** Neither obvious
  >    product fault was caught in 400 reads. Reasons: `failOnClosed = true` turns a late abort into a failed read; only about 9% of reads
  >    succeed at all (34 of 400, so 3 or 4 per test run, and possibly none under load, which makes the success branch empty); and
  >    `task.cancel` hides an unconditional timer. The design must state the exact mutation, and how the test makes the success-at-the-deadline
  >    case happen and proves it did (a planted finish on each side of the deadline, for example with `failOnClosed = false`). It must also
  >    say how "past the timer thread's queue" is observed. `deadlines` is private, and a wrong abort then goes to the `kills` pool, which
  >    has no order, so passing the timer's queue is not enough.
  - Exact mutation: RESOLVED (m1 and m2, each tied to the test it turns red).
  - Make the success at the deadline happen, and prove it: RESOLVED (`onClose` hook, "the read must succeed, with 0 aborts").
  - "Past the timer's queue": RESOLVED (the wait ends on the abort itself; no queue order is assumed).
- skeptic-design-1.md #4:
  > 4. **D10: "nothing else binds 127.0.0.2" is false.** `SqlConnectorRebindingSpec:43`, `SqlEgressSocketFactoriesSpec:85`,
  >    `SqlHostSeamCancelSpec:63`, `SqlHostSeamMysqlCancelSpec` and `SqlDriverErrorCancelSpec:58` use it, most with a kernel-chosen port. CI
  >    runs two test JVMs at once, and other lanes share this desktop. A port free on 127.0.0.1 can be held there on 127.0.0.2, so the
  >    collision becomes rarer but its cause stays. Either use a loopback address that only this spec's pair uses, or correct the premise and
  >    justify what remains. The test must keep an address other than 127.0.0.1.
  - RESOLVED (D10: port on 127.0.0.1 first, then 127.0.23.26, used only by the helper; 0 hits today; it says other specs use 127.0.0.2).
- skeptic-design-1.md #5:
  > 5. **D5: define the "never-quoted" markers and make them differ early.**
  >    - The tests under "a reply that cannot be read at all" check what the console appender PRINTS. The raw log event does carry the
  >      reply text there, and `UnreadableReplyFilter` drops it at the appender only. A spec-wide capture of raw events that includes those
  >      markers would go red on correct code. State that they are outside the raw check, or that the spec-wide check runs through the
  >      appender's filters.
  >    - Those tests compare `Marker.take(8)`. Own markers with a shared start (`reply-only-...`) would not separate them. Require
  >      markers that differ within the first eight characters, or change that line without weakening it.
  >    - Say where the spec-wide capture lives: `during` takes a body, so a before-all/after-all form is needed, and its end must still fail
  >      the run.
  - Unreadable-reply markers outside the raw check: RESOLVED (D5 group 3).
  - Markers that differ within 8 characters: RESOLVED (D5).
  - Where the capture lives and how it fails the run: RESOLVED (D3's open form; the LAST test reads it). How long that test waits is new, see CR1.

### Criterion drift

Unchanged, word for word.

### Verdict: REFUTE

Two narrow corrections to the text. Everything else is ready to build.

### Change Requests

1. **The late-leak check cannot do what C4 and the driver's first proof demand in OAuthTokenClientSpec.** The section "Late leaks" says that the last
   test settles 300 ms, and also that each spec is red on a leak 1 s after the call. In this spec the whole run from the first call to
   the last read takes 0.8 s, so a leak that comes 1 s after ANY call is missed (probe above: 0 of all planted lines seen). The `ECHO`
   case is the worst: only the second-last test sends that text. Required, in design.md and task 3.2:
   - the last test of each of the three specs reads only after a named time has passed since the spec's last guarded call, longer than the planted
     delay (for example 1.5 s), measured from that call, so the specs with long tails pay nothing;
   - say that the bound is what the check covers: a line later than that is not seen;
   - for OAuthTokenClientSpec plant the late leak in the logging test's own call (the secret and `ECHO`), not only in earlier calls.
   This is a new negative check that needs an observation time. It is not a longer timeout in the sense of C2.

2. **D9 does not require the driver's second proof.** The driver asks that the difference is not noisier than the ratio was. D9 only asks that it is
   "clearly further from its limit, relative to its spread", with no number of runs, no measure of spread and no value for "clearly", so two
   people could judge the same figures differently. A difference of two readings can also be noisier while passing that sentence.
   Required, in D9 and task 3.3: name the number of paired runs (for example 20 alone and 20 with the heap), the measure (for example the
   standard deviation and the maximum of both figures), and the pass condition: the excess spread is not larger than the plain ratio's from
   the same runs, AND the largest excess on correct code stays below 0.5 with a stated margin. If not, stop and report, as now.

### Non-blocking notes

- Late leaks: name the level of each open capture. Both `during` calls in the OAuth and header specs use INFO today; an open capture at `ALL`
  could catch Pekko debug lines that production never writes. An inner `during` also changes the root level while it runs.
- Late leaks: ScalaTest runs tests in the order written, so the "last" test must stay the last one in the file. Say so in a comment there.
- D8: ten rows and `read(...)` must finish within the 2 s deadline under load; if the finish loses, the test must fail clearly, not skip.
- D11, when the driver answers: the wait belongs to the Discard tests, not to `openPipeline`, which the other tests share.
