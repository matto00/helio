## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed: uncommitted plan on HEAD cb5ad311503ffcb6d87c70278e95d960a504fad0.

### What I verified (with evidence)

- **Round 1, change request 1 (the failing example's own converse): addressed.** Decision 1 H1 now measures its overhead
  and its time to the raise; Decision 3 has a numeric margin rule (at least half the allowance, at the CPU set that was
  red) with ordered remedies; task 3.3 and C2 name this request first; the "removes the race" claim is limited to setup
  calls. Against `AssistantConversationRoutes.scala`: the tier guard and `userDefaultModel` do run before
  `withRequestTimeout`, so the "pre-raise prefix under 2 s" rule is about a real exposure.
- **Round 1, change request 2 (the sweep changes more than CPU): addressed, and the mechanism works here.** I ran
  `JDK_JAVA_OPTIONS=-XX:ActiveProcessorCount=4 taskset -c 0 java -Xmx2g -XX:+PrintFlagsFinal -version`: G1 on, Serial off,
  `CICompilerCount = 3`, so on ONE CPU the JVM keeps the 4-CPU shape. The extra "NOTE: Picked up" line does not break the
  sbt launcher's version check (`~/.local/bin/sbt:213` keeps only "java/openjdk version" lines). `Test / envVars` is
  layered over the inherited environment (build.sbt comment), and the plan confirms the flags in the fork anyway.
  CPUs 0 and 6 are siblings (`thread_siblings_list` = 0,6). The MISTAKES.md invocation exists (line 358). Three runs per
  step, load average and compile-first are all in Decision 2 and C1.
- **Diagnosis against the CI logs.** Both have the 2 s timeout on `POST /api/assistant-conversations` immediately before
  the failure, thrown in `newConversation`; `ConverseRequestTimeoutSpec:` is the first suite header (620 / 626), with
  `DraftSaveRaceSpec:` about 3 s later. The two suites are the only ones running.
- **Fix mechanism against the harness.** `bindApi(route)` takes a route and `callApi` takes a binding; tokens, store and
  transport switch are shared. A second binding with its own settings fits without production changes. The 20 s value is
  below the spec's 30 s idle-timeout, and the plan covers the client `Await` and the unbind.
- **ACs map to tasks:** 1 to 1.3-1.5; 2 to 2.1; 3 to Decision 1 H5 and 3.1; 4 to 4.1; 5 to 4.2 (must be red on the
  converse, not the create); 6 to 4.4. No contract change, so `skip_specs` is right.

### Verdict: CONFIRM

### Non-blocking notes

- The third remedy (changing the 4 s / 6 s spacing) cannot widen a thin PRE-RAISE margin: that prefix is bounded by the
  2 s default, which the plan keeps. If priming does not fix it, bring the numbers back; do not record a pass.
- Priming happens in `beforeAll` through the setup binding, so its own first-request cost must be covered by the 20 s value.
- Thread dumps, class-load logging and JFR slow the request. Take them in runs separate from the timing runs.
- "The same request succeeds about 0.2 s after the failed one" is not a logged fact I could find; the logs bound the
  create plus the start of the converse at about 1.2-1.4 s. The conclusion (slow once, not stuck) still holds. Soften it,
  or cite the line, when 1.1 checks the reading.
- In the example 2 upper bound (8000 ms) the 6 s converse timeout leaves 2 s, and in the last example (3500 ms) the 2 s
  default leaves 1.5 s. State those allowances explicitly when writing the verdicts, because the parenthesis in the margin
  rule does not list them.
