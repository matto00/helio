## Skeptic Report — design gate (round 4, skeptic-design-4.md)

Reviewed at HEAD 9004b57f4b12d9a83744a71c47d49498ebb20d67. There is no code yet; the change directory is untracked.

### What I verified (with evidence)

- **Spawn-cwd guard:** `READY ambient=/home/matt/Development/helio branch=task/bound-instance-source-read-heap/HEL-1987`.
- **Round-3 CR1 (fairness in release as well as acquire): resolved.**
  - D5 (design.md:183-193) now changes both paths. In `acquire`, a new claim queues while any aged waiter exists. In `release`, the arrival-order walk stops at the first aged waiter that does not fit. Waiters ahead of it are still checked first.
  - Task 2.1 asserts that the queued small claim stays ungranted across a release that frees less than the aged waiter needs, and is granted only after that waiter. It also checks that with fairness off the small claim is granted.
  - Task 4.2 adds the mutation "fairness in `acquire` only, `release` unchanged" (red).
  - The spec splits the scenario into "has just started waiting" (spec.md:46-49) and "waited past the fairness threshold" (spec.md:51-55). Both agree with the requirement text (spec.md:16-18).
  - **HEL-1961's pools are unchanged.** `WeightedReadPool.release` (DefaultReadPools.scala:50-61) is the grant-every-fitting-waiter walk. The option defaults to off, and `DefaultReadPools` constructs with `new WeightedReadPool(bytes)`.
  - **C1 holds.** Only waiters are held back, and waiters hold nothing. Holders' grows are stated as still granted when they fit. See CR 3 for a gap in how that is built and tested.
- **Round-3 CR2 (claim wait vs Pekko's 20 s request timeout): partly resolved; see CR 1.**
  - D5 (design.md:161-176) now has a caller-passed bound: request-bound units use `SourceRowsRequestWaitSeconds` (candidate 10 s) and background units use `SourceRowsBackgroundWaitSeconds` (30 s). Both are named in D9 (vi), along with HEL-1961's pre-existing 30 s gap.
  - Task 2.6 adds one sample case at the real bounds and the real request timeout, red with the background wait. Task 4.2 has the matching mutation.
  - **The forbidden files are not needed.** I checked that a caller-passed bound can be built without `api/ApiRoutesServiceWiring.scala` or `api/http/TopLevelErrorHandlers.scala`:
    - `PipelineRunService.submit` (PipelineRunService.scala:175-199) already carries `triggerSource`. The scheduler passes `Scheduled`, the hook path has its own, and `PipelineAutoRunDebounceFirer.submitAutoRun` calls `submit`. So the bound can be derived inside the service and passed to the execution backend.
    - The sample, preview, refresh and infer services are called from route files, not from the wiring file.
    - The wiring file only constructs services (for example line 103, `HookTriggerService`). No constructor needs to change for a per-call parameter.
    - This is implementable as stated. The executor's enumeration in task 1.6 is the right place to confirm the trigger mapping.
- **Round-3 CR3 (dataset claim estimate): resolved.** D2 (design.md:104-107) names `restRowBytes` over the pre-read `JsArray`, with a 1.10 x fit on dataset shapes and a fallback `SourceRowsClaimBytesPerDatasetValue`. Task 1.6 lists both.
- **Round-3 non-blocking notes: all addressed.**
  - The spec now says "unless its estimate alone exceeds the pool's capacity" (spec.md:13).
  - D5 says the claim wait, connection acquisition and read deadline happen in sequence, without a "60 s" claim.
  - D9's last bullet states that, in a capped group, the SQL/REST roots still depend on completion order.
  - D5 cancels abandoned waits via `Acquisition.cancel`.
- **Task 1.6 hand-off: well defined.**
  - It lists the coefficients to fit, the request-bound/background enumeration, the D7 rules with the rule-2 go/no-go, the D9 (i-a)-(v) list with the PostgreSQL/MySQL ceilings and the slow-upstream variants, and options A-D without choosing.
  - It then says STOP before task 3.
  - D9 (vi) adds the wait bounds to the ruling.
- **The walk is sequential, and secondaries load one at a time.** This is the basis of CR 1.
  - `makeContext` is built once per walk (EngineTreeWalkOps.scala:179).
  - `loadSource` re-enters `loadRowsWithStats` per secondary (InProcessPipelineEngine.scala:256-261).
  - D4 makes each secondary its own unit, claimed when its step runs.

### Verdict: REFUTE

Round 3's CR1 and CR3 are resolved. The fix for CR2 has one remaining defect, and the revision introduced two smaller inconsistencies. All three are text-level fixes to the plan.

### Change Requests

1. **The request-bound wait is bounded per claim, but one request can make several claims in sequence, so the total can still pass Pekko's 20 s.**
   - A request-bound run, dry run, or step or Output preview first takes its root group claim, waiting up to 10 s. Its walk then takes one more claim per join/union/lookup secondary (D4), and steps run one at a time.
   - Under a full pool, a pipeline with one join can wait 10 + 10 = 20 s on claims alone. With two joins it can wait 30 s. Pekko then answers its generic 503, with no `Retry-After` and no curated message. This is the round-3 CR2 failure mode, which D5 says the bound prevents ("reaches the client well before 20 s").
   - D4 also does not say which bound a secondary unit gets. A secondary inside a background run versus a request-bound run is left to the implementer.
   - Required:
     - Make the request-bound bound a **deadline shared by every claim of that request**: the group claim and every secondary claim wait at most until one absolute instant, set when the request's work starts. Alternatively, cap the sum of claim waits.
     - State in D4 that a secondary claim inherits its run's bound or deadline.
     - Extend task 2.6's real-timeout case, or add one, to a step preview or dry run with at least one join secondary against a pool held full. It must receive 503 + `Retry-After` + the curated message before 20 s. It must be red with per-claim 10 s waits and two joins.
     - If the owner should rule on this instead, add it to D9 (vi) as a named residual.

2. **D1 and Risks still say small reads are "never queued behind a large one", which contradicts the fairness rule.**
   - design.md:73-74 says "small reads (any claim that fits the free capacity) are never queued behind a large one". The Risks section (design.md:304-305) says "small reads are never queued behind large ones".
   - Under D5's fairness rule, after `SourceRowsFairnessMillis` they ARE queued. This is the owner-facing description of the cross-tenant trade-off (D9 i-a), so it must be accurate.
   - Required: qualify both sentences with "until a larger claim has waited past the fairness threshold", matching spec.md:16-18.

3. **The fairness exemption for non-waiting grows has no mechanism and no test.**
   - D5 says holders' grows "are still granted when they fit". But a grow is an `acquire` with `maxWait = 0` (DefaultReadPools.scala:32-40, the same entry point as a claim).
   - The natural acquire-side fairness check ("not granted out of order while any aged waiter exists") would also refuse grows. Running loads would then fail busy while an aged waiter exists, against the stated rationale that letting them finish frees capacity. This also changes the D9 (ii) overflow-refusal rate the owner rules on.
   - Nothing in 2.1, 2.2 or 4.2 would catch this.
   - Required:
     - State how the pool tells a grow from a claim, for example an explicit `bypassFairness`/grow entry point (not an implicit `maxWait == 0` convention).
     - Add to 2.1: with an aged waiter present, a holder's grow that fits is granted.
     - Add a 4.2 mutation: apply fairness to grows. It must turn that case red.

### Non-blocking notes

- Task 3.1 lists "claim coefficients" generically. Name `SourceRowsClaimBytesPerDatasetValue` (the conditional fallback) there too, so a fallback fitted in 1.6 is not missed.
- D5 uses "insight-free async run paths" in the list of background units. The phrase is unclear; let the task 1.6 enumeration replace it with the concrete trigger list.
