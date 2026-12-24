## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed: uncommitted plan on HEAD cb5ad311503ffcb6d87c70278e95d960a504fad0.

### What I verified (with evidence)

- **The premise correction is right.** Both CI logs have `Request timeout encountered for request [POST
  /api/assistant-conversations Strict(2 bytes)]` (51373922767 at 16:01:30.334, 51296645290 at 09:29:00.272) immediately
  before "should answer 200 with the reply *** FAILED ***", stack frame `ConverseRequestTimeoutSpec.newConversation`.
- **First suite of its JVM, one neighbour: right.** `ConverseRequestTimeoutSpec:` is log line 620, before any other
  suite; `DraftSaveRaceSpec:` follows about 3 s later. Two `--add-opens` warnings and two separate logback
  initialisations show two JVMs, and `testForkedParallel := false` is in build.sbt. H3 has no support in the logs.
  `DraftSaveRaceSpec` was opening and closing Hikari pools until the moment of the timeout (its own JVM and Postgres).
- **"Slow once, not stuck": consistent.** In the second example the quick user's create plus converse reach the model hop
  at 16:01:31.526 (1.2 s after the timeout) and 09:29:01.658 (1.4 s after).
- **No production hang indicated.** The create is tier guard, user default model, `service.create`, outcomes. Nothing in
  the logs points at a blocked path, and the H5 stop rule is correct.
- **The preferred fix is valid Pekko HTTP.** `javap` on pekko-http-core 1.1.0 (the resolved jar) shows
  `ServerBuilder.adaptSettings` / `withSettings`, `ServerSettings.mapTimeouts` / `withTimeouts` and
  `Timeouts.withRequestTimeout(Duration)`. Settings belong to a binding, so one `Route` can be bound twice in one
  ActorSystem with different request-timeouts. The client uses `Http().singleRequest` with the binding's port, and the
  conversation store, tokens and `switch` are shared, so an id created on one binding works on the other. For the CREATE
  this does remove the race.
- **Mutation 4.2 is a real guard check.** `withRequestTimeout(converseRequestTimeout, ...)`
  (AssistantConversationRoutes.scala:300) is the only raise. Without it, a 4 s model reply on the 2 s binding is cut.

### Verdict: REFUTE

The diagnosis and the fix mechanism are sound. Two gaps would let the same example stay flaky, or let a probe mislead.

### Change Requests

1. **The plan never examines the failing example's own measured request, which has the same exposure.** After the fix the
   first converse in the JVM still runs on the 2 s binding, cold for everything the create did not warm (Claude client,
   tool definitions, turn append). It has two hard budgets:
   - (a) the model answers after 4 s and the converse timeout is 6 s, so everything else must fit in **2 s**;
   - (b) the tier guard and default-model lookup run BEFORE `withRequestTimeout` (routes file, around lines 262-300), so
     the 2 s Pekko default applies until the raise is reached.

   The CI logs put the first create+converse at 1.2-1.4 s to the model hop, before the append and re-read. That is a large
   part of 2 s on a machine that has just missed 2 s. If it overruns, the same example fails again, as a 503.
   Decision 3's list (setup creates, `awaitLanded` GETs, the 8000/3500 ms bounds) omits this request, and task 3.3 says
   "every OTHER example", which excludes it. Required:
   - Add this request to Decision 3 and to task 3.3. In 1.3/1.4 also measure the first converse's non-model overhead
     (elapsed minus the 4 s delay) and its time to the raise, at each CPU set, including the one that is red for the create.
   - Say what happens when a measured margin is thin. At present a "verdict" has no consequence. State the rule (a margin
     threshold) and the allowed remedy: for example, prime the converse path once through the generous setup binding, or
     change the 4 s / 6 s spacing with the relation "delay > 2 s default and delay < converse timeout" kept and the
     measured numbers cited. The rule must cover any other call left on the 2 s binding, including `awaitLanded`'s GETs.
   - Correct the claim "That removes the race instead of narrowing it" so that it covers the create only.

2. **The CPU sweep changes more than CPU, so it can produce a red with a different cause than CI's.** I ran
   `taskset -c <set> java -XX:+PrintFlagsFinal -version` here (JDK 21): with 1 CPU the JVM switches from G1 to SerialGC;
   with 4 CPUs it uses G1 and 3 compiler threads, with 1 or 2 CPUs only 2. `availableProcessors` also drops, and default
   pool sizes derived from it can follow. CI's JVMs see 4 processors. Required in Decision 2 and tasks 1.3/1.4/2.1:
   - Either pin the forks to CI's shape at every step (e.g. `-XX:ActiveProcessorCount=4` through a local, uncommitted,
     non-secret JVM option) so that only CPU time varies, or record GC, compiler threads and `availableProcessors` at each
     step and do not rest the H1/H2 conclusion on a step where they differ from CI's.
   - Name the exact CPU ids. On this machine 0 and 6 are SMT siblings of one core, so `0,6` and `0,1` are different
     allowances; `0,6` is a useful step between 1 and 2 cores.
   - Confirm that the restriction reached the forked test JVM (`taskset -cp <fork pid>`, or `availableProcessors` logged by
     the probe). Use the in-process form recorded in MISTAKES.md
     (`nice -n 19 sbt -J-Xmx3g -batch -Dsbt.server.autostart=false "testOnly ..."`), so no already running server can
     supply an old affinity or environment.
   - Repeat each step at least 3 times and record all values with the load average: two other lanes share these CPUs, and
     one reading per step cannot separate H2 from their noise. Compile before restricting CPUs.

### Non-blocking notes

- H1's third prediction is nearly a restatement of the second if the "unmeasured request" is another create. Use a
  different route (e.g. `GET /api/assistant-conversations`) as well; that separates generic JVM/Pekko/Slick cold start from
  the create's own path, and helps AC1's "says where the time goes".
- `awaitLanded` also `.json`-parses with no status check. The status-and-body failure of task 3.2 is as useful there.
- The second binding must also be unbound in `afterAll`. The generous value should be stated (production's 20 s is the
  natural one), and it must stay consistent with the 20 s client `Await` in `newConversation`, or that `Await` becomes the
  opaque failure.
- `## Standing Constraints` in tasks.md is empty. Fill it or drop it.
- Mutation 4.3 is under a probabilistic reproduction: run it as many times as the 2.1 red and report the ratio.
- For triage, not this ticket: both CI runs also log an "Unhandled exception ... RejectedExecutionException" at the end,
  from the third example's 8 s model reply landing after the DB pool is closed. It is teardown noise and not the cause here.
