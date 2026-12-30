## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed at ed2e672f49a85d75f3cac3a9f0a1a1c326680413 (artifacts uncommitted; design.md blob 28e2e048, tasks.md 57f97a2d, proposal.md 8a733d62).
`prior-reports.sh`: `READY count=2`. This round is a text and code reading; no new probe was run.

### What I verified (with evidence)

- **Late leaks (round 2, CR1).** design.md now makes the last test read only when 1.5 s have passed since the spec's last guarded call,
  measured from that call. That is longer than the planted 1 s, so the leak my round-2 probe showed as missed is now inside the window.
  Read against the specs: `WebhookSigningSecretSpec` and `OutboundHeadersNotQuotedSpec` have long tails after their last guarded call, so
  they wait for little or nothing. The bound and its limit are stated, the levels are named (INFO; `ALL` where it is `ALL` today), and task 3.2 has
  both OAuth plants in the logging test's own call.
- **D9 (round 2, CR2).** `RequestCpu.excessBelowHashedMap` takes the fraction as a parameter (default other than 0.5), so "the SAME 0.5" is possible
  without a helper change. The measurement now has a run count, a measure and a pass condition that two people would judge alike.
- **D11.** `mode.ts`: the Discard test records after the draft actions and before the click, and ends with `toEqual([])`; the plan leaves both
  alone. `openPipeline` in `ui.ts` waits only for the row count, not the saved rows, so the missing wait is real, and it is shared with the save
  tests, so putting the wait in the Discard tests is right.
- **D10.** `127.0.23` has 0 hits in `backend/src/test`.
- **D1 to D8 and D10.** Read again in full; causes and fixes match what the two earlier reports recorded as sound. I rest on their probes here and did not
  repeat them. Round 2's text is overwritten, so I could not diff it.
- **Consistency.** Proposal, design and tasks agree; all eleven tests have a red, a green, a mutation and a repeat task; no TODO or deferred
  decision remains; no product file, schema or spec is in the plan, and `skip_specs` is right for that.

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
  - Spec quoted without the deciding words, false "never loaded": RESOLVED (D11: "small PRODUCT fault against `pipeline-draft-mode-ui`", with the exception).
  - Cause text: RESOLVED (D11: "When the answer arrives DURING the draft it is stored but not held").
  - Report before the test is edited: RESOLVED (D11 records it as reported with proof; no test is edited yet, the tree holds only this folder). See
    "Owner answer" below for what I could and could not confirm.
  - The change must say the late-answer case is not covered: RESOLVED (D11: "and that the test no longer covers it").
- skeptic-design-1.md #2:
  > 2. **Remove D11(b): its cause cannot occur and its fix weakens the check.** filter, sort, compute with `$duration_s / 60` and limit are all
  >    evaluated in the browser. `buildDraftPreviewRequest` returns `null`, so this spec never sends `draft-preview`. Task 1.11 cannot
  >    reproduce it honestly. The click-time note and the "taken out" requests would add an exemption with no failure behind it, against C2.
  >    "A scheduler not disposed on Discard" cannot turn this test red either. Keep the strict `toEqual([])`, and name one mutation that
  >    does work here, for example dropping the `held` seed so that Discard refetches a loaded preview.
  - Remove (b), its note and its exemption: RESOLVED (absent; "strict `toEqual([])` stay exactly as they are").
  - Name a mutation that works: RESOLVED (D11: "dropping the held rows").
- skeptic-design-1.md #3:
  > 3. **D8: name a mutation that really turns "never both succeed and abort" red, and shape the test so it does.** Neither obvious
  >    product fault was caught in 400 reads. Reasons: `failOnClosed = true` turns a late abort into a failed read; only about 9% of reads
  >    succeed at all (34 of 400, so 3 or 4 per test run, and possibly none under load, which makes the success branch empty); and
  >    `task.cancel` hides an unconditional timer. The design must state the exact mutation, and how the test makes the success-at-the-deadline
  >    case happen and proves it did (a planted finish on each side of the deadline, for example with `failOnClosed = false`). It must also
  >    say how "past the timer thread's queue" is observed. `deadlines` is private, and a wrong abort then goes to the `kills` pool, which
  >    has no order, so passing the timer's queue is not enough.
  - Exact mutation: RESOLVED (D8: m1 and m2, each tied to its test).
  - Make the success at the deadline happen, and prove it: RESOLVED (D8: `onClose` hook, "The read must succeed, with 0 aborts").
  - "Past the timer's queue": RESOLVED (D8: "The wait ends on the abort itself").
- skeptic-design-1.md #4:
  > 4. **D10: "nothing else binds 127.0.0.2" is false.** `SqlConnectorRebindingSpec:43`, `SqlEgressSocketFactoriesSpec:85`,
  >    `SqlHostSeamCancelSpec:63`, `SqlHostSeamMysqlCancelSpec` and `SqlDriverErrorCancelSpec:58` use it, most with a kernel-chosen port. CI
  >    runs two test JVMs at once, and other lanes share this desktop. A port free on 127.0.0.1 can be held there on 127.0.0.2, so the
  >    collision becomes rarer but its cause stays. Either use a loopback address that only this spec's pair uses, or correct the premise and
  >    justify what remains. The test must keep an address other than 127.0.0.1.
  - RESOLVED (D10: port on 127.0.0.1 first, then 127.0.23.26, "other specs do use 127.0.0.2").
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
  - Where the capture lives and how it fails the run: RESOLVED (D3's open form; "Late leaks").
- skeptic-design-2.md #1:
  > 1. **The late-leak check cannot do what C4 and the driver's first proof demand in OAuthTokenClientSpec.** The section "Late leaks" says that the last
  >    test settles 300 ms, and also that each spec is red on a leak 1 s after the call. In this spec the whole run from the first call to
  >    the last read takes 0.8 s, so a leak that comes 1 s after ANY call is missed (probe above: 0 of all planted lines seen). The `ECHO`
  >    case is the worst: only the second-last test sends that text. Required, in design.md and task 3.2:
  >    - the last test of each of the three specs reads only after a named time has passed since the spec's last guarded call, longer than the planted
  >      delay (for example 1.5 s), measured from that call, so the specs with long tails pay nothing;
  >    - say that the bound is what the check covers: a line later than that is not seen;
  >    - for OAuthTokenClientSpec plant the late leak in the logging test's own call (the secret and `ECHO`), not only in earlier calls.
  >    This is a new negative check that needs an observation time. It is not a longer timeout in the sense of C2.
  - Named time, longer than the plant, measured from the last guarded call: RESOLVED ("1.5 s (one named constant) ... measured from that call").
  - The bound is stated: RESOLVED ("a line later than that is not seen, and the code says so").
  - OAuth plant in the logging test's own call, secret and `ECHO`: RESOLVED (last sentence of "Late leaks"; task 3.2).
- skeptic-design-2.md #2:
  > 2. **D9 does not require the driver's second proof.** The driver asks that the difference is not noisier than the ratio was. D9 only asks that it is
  >    "clearly further from its limit, relative to its spread", with no number of runs, no measure of spread and no value for "clearly", so two
  >    people could judge the same figures differently. A difference of two readings can also be noisier while passing that sentence.
  >    Required, in D9 and task 3.3: name the number of paired runs (for example 20 alone and 20 with the heap), the measure (for example the
  >    standard deviation and the maximum of both figures), and the pass condition: the excess spread is not larger than the plain ratio's from
  >    the same runs, AND the largest excess on correct code stays below 0.5 with a stated margin. If not, stop and report, as now.
  - Number of runs: RESOLVED (D9: 40 paired, 20 alone and 20 with the heap; task 3.3).
  - Measure: RESOLVED (mean, standard deviation and maximum of both ratios, from the same readings).
  - Pass condition with a margin, and stop if not met: RESOLVED (spread not larger over all 40, largest excess at most 0.35, "stop and report").

### Owner answer (D11)

`events.jsonl` of this run has no escalation record for it. The words "Steady test, no ticket" also appear, with the matching question, in
background text copied into my context, whose author is not established. I treat the answer as the driver's claim. The verdict does not rest on
it: leaving the product alone is what C1 and AC5 require anyway, and the fault stays visible in the design and the PR.

### Criterion drift

Unchanged, word for word.

### Verdict: CONFIRM

### Non-blocking notes

- D9: the spread over all 40 runs mixes two conditions. The plain ratio jumps between them (about 0.12 alone, about 0.48 loaded), so its pooled spread is
  large and easy to beat. The 0.35 maximum is the condition that really protects the test. If the excess is noisier than the ratio INSIDE a
  condition, say so in the PR in plain words, and keep the raw `MEASURED` lines beside `r2-noise.md`.
- D9: "with the planted heap" must bring the plain ratio near the seen 0.48 to 0.52; if it does not, the loaded half proves little. Report the figure.
- Late leaks: a `during` inside an open capture restores the root level it found, so close the open capture last (after all tests), and restore the level
  it found at the start.
- D11: record the owner's answer in this run's event log or the PR text, so that a later reader can find it.
