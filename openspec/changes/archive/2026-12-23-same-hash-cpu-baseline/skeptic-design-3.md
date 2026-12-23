## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed at HEAD 4f50199c2b88e85197c31e4825711aa8fe3b555a. The change dir is untracked: ticket.md, proposal.md, design.md,
tasks.md, workflow-state.md, skeptic-design-1.md and skeptic-design-2.md.

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` printed `READY ambient=... branch=task/same-run-cpu-baseline/hel-2248`.
- **RequestCpu.scala (read in full):** `BudgetMs = 600.0`, `Probe = 16000`. `best` takes the minimum of three
  `millis` runs. `millis` reads process CPU through `getProcessCpuTime` and prints `MEASURED` in a `finally`. The
  object holds no mutable state, which is consistent with the planner's note that it has no shared cause with HEL-2249.
- **Inventory:** `git grep "RequestCpu\.\(BudgetMs\|best\)" backend/src/test` finds 12 `BudgetMs` assertions in the 5 specs:
  DraftPreview 39/63, DraftSave 65, Proposal 122, Step 62/63/77/90 and Source 65/66/84/130. Step (keys/targets) and
  Source (headers/parameters) each measure two probes back to back, which matches the design's "shared series" for those
  pairs. DraftSaveSameHashSpec:56-66 has no warm-up, so D4 is grounded.
- **Canonical spec:** `openspec/specs/request-name-limits/spec.md` uses the same words in both CPU scenarios: "far
  less CPU than building a hashed map of those names". A bar of 0.8 hashed maps follows that wording. "Modified
  Capabilities: None" is correct.
- **Planning figures, checked against the raw runner output in `.concertino/scratch/HEL-2248/measure/`:**
  - b (b-run1/b-run2, from TmpBaselineProbeSpec.scala.txt, warmed, 3 runs each). HashMap@16000 ran 530/540/540 and
    580/570/560, so the minima are 530 and 560. HashSet minima 520 and 550, VectorMap 1400 and 1500, `keys ++ empty`
    1020 and 1080, HashMap@32000 2020 and 2170, JsonParser bodies 0-30 ms. These match the design.
  - g (g-run1/g-run2; each minimum divided by 530). Draft save 270/250 gives 0.51/0.47. Analyze 210/170 gives 0.40/0.32.
    Preview step config 190/180 gives 0.36/0.34. Frame row 110/140 gives 0.21/0.26. Rename keys 50/60 gives 0.09/0.11.
    Targets 70/100 gives 0.13/0.19. Pipeline create 40/60 gives 0.08/0.11. GET 50/40 gives 0.09/0.08. Headers 130/130
    gives 0.25. Parameters 90/90 gives 0.17. Static 80/70 gives 0.15/0.13. Schema 120/80 gives 0.23/0.15. All of them
    match. All 5 spec files passed in both runs.
  - r (r-*.txt). Draft save 18110, analyze 5560, rename keys 4300, pipeline create 2970, headers 2690, preview step
    config 1920, and GET 1610/1640/1590. These match 34 / 10.5 / 8.1 / 5.6 / 5.1 / 3.6 / 3.0 b. Apart from GET, these are
    single cold first runs, because the status assertion threw after run 1. The figures are large enough that this does
    not matter. The r files show only the path `scratch/HEL-2248/prefix/`, not a SHA. D5 now requires
    `git rev-parse HEAD` in the R1 output, which closes that gap for the real evidence.
  - HEL-2221's archived mutations.md:8-9 has M2 (readStringMap TreeMap off) at 1120/920 ms, where only the source spec
    goes red, and M3 (stringMap TreeMap off) at 1860 ms, where only the stored-config GET goes red. This matches the D2
    table. M3 alone does not turn preview step config red, which is why that row adds "plus the decoder's check skipped".
- **D2 arithmetic:** 0.8/0.51 = 1.57. One stray map gives 1 + g >= 1.08, and 1.08/0.8 = 1.35. Pre-fix 3.0/0.8 = 3.75. The
  acceptance rule is green <= 0.6, R2 > 0.8 with the CPU assertion red, and R1 >= 1.6. Every probe's planning figures
  sit inside this rule, and the rule has a "stop and escalate, never move the bar" exit.
- **Round-1 change requests:**
  - CR1 (measure first): done. b, g and r were measured, and I checked them above.
  - CR2 (a red that represents the pre-fix cost): done. R1 runs on the real pre-fix tree with a margin of 2 x F.
  - CR3 (cost and the CI deadline): done. The Risks section estimates about 17-20 s locally, and D6 and task 2.13 record
    the legs' wall time.
  - CR4 (meter and placement): done. D1 uses the same process-CPU meter, runs back-to-back pairs inside one test, and
    prints the figures when the request throws.
  - CR5 (per-probe mutation mapping): done. The D2 table has 12 rows that name M2, M3 or a one-map slow refusal at a
    named check site.
- **Round-2 change requests:**
  - CR1: option (a) was taken (F = 0.8). The proposal sentence now says "at most 0.8 of that baseline".
  - CR2: done. The per-probe table gives the predicted ratio, and with a single-map slow refusal every row predicts red
    at 1.35x or more.
  - CR3: done. The green rule applies to every CI attempt, with an escalation exit. Task 2.13 is added.
  - Round-2 non-blocking notes: the task-number reference is now fixed (2.12). The tree SHA is printed in R1. "Only
    same-run ratios count" is stated. The draft-save note says its 34 b comes from writing the steps.
- **The merits of 0.8:** a bar below one map is the only kind that catches HEL-2221's own "stray `Set ++ Set`" class on
  every probe. It also follows the spec's wording directly. The ratio cancels the slowdown that hits both sides: the
  minimum of three baselines sits in the denominator, and when the previous request's background work leaks into a
  window it raises the baseline, which tends to make the bar more lenient, never stricter. Not yet shown: does CI
  inflate both sides alike? The request runs on several threads, including JIT and GC threads, while the baseline is a
  single-threaded `String.equals` loop. The design does not claim to know. It measures this on two CI attempts and
  escalates above 0.6, and that is the right handling for an empirical unknown.

### Verdict: CONFIRM

The plan is sound enough to implement. Every change request from rounds 1 and 2 is addressed. I checked the figures
against the raw output and they match. The bar follows the spec, and its acceptance rule has explicit escalation exits.

### Non-blocking notes

1. **The draft-save green margin is tight against the 0.6 acceptance rule.** The worst planning g is 0.51. The design's
   own 10-20% run-to-run spread puts it at 0.56-0.61, so task 2.9 may hit its escalation exit on draft save alone, even
   on this machine. D4's warm-up may lower g. If it does not, raise the escalation early (after 2.8) rather than
   rerunning until a figure lands under 0.6. A rerun-until-green would be moving the bar by sampling.
2. **The warm-up on the pre-fix tree.** On c7a0af5c9 the D4 warm-up is not refused. It writes 16,000 steps (about
   18 s), and if it asserts 400 it throws before any measured pair. Draft save then becomes a sixth "blocked by an
   earlier assertion" probe for R1. D5's "every one of the twelve must reach its request" rule already covers it, but
   the design lists only five.
3. **Task order.** Task 2.1 (R1) runs "the new assertions", which only exist after tasks 2.3-2.7. Write the spec
   changes, run R1/R2 and commit the red output, then run the green tasks. The C12 red-first rule is about committing
   the red run before the green claim, not about writing the test after the red run.
4. **Preview step config, R2 row.** The row says "M3 plus the decoder's check skipped, or one map before it". Pick one
   and record which in mutations.md. One map is the one that matches the ">= 1.34" prediction.
5. **R2's acceptance bound.** The rule is only "> 0.8", although the table predicts 1.08 or more. If a mutation lands
   at 0.81-1.0, report it as a weaker-than-predicted red, not as a clean pass.
6. **Wording in D2.** "2x or more on nine of twelve" is wrong. Only draft save is below 2x: analyze-proposal is exactly
   2.0 (0.8/0.40), and the other ten are above. That makes 11 of 12, or 10 if analyze-proposal is counted as below. It
   is cosmetic.
7. **The CI wall-time rule.** D6 records the legs' wall time before and after, but it has no threshold. If the added
   ~17 s, or up to 3x that on CI, pushes a leg toward ci-sbt's 720 s deadline, say so in the PR rather than only
   recording it.
