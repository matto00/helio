## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD 4f50199c2b88e85197c31e4825711aa8fe3b555a. The change dir is untracked: ticket.md, proposal.md, design.md,
tasks.md, workflow-state.md, skeptic-design-1.md.

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` printed `READY` for the worktree and branch.
- **RequestCpu.scala (52 lines, read in full):** `BudgetMs = 600.0`, `Probe = 16000`. `best` is the minimum of three
  `millis` runs, and `millis` reads process CPU and prints a `MEASURED` line in a `finally`. The design's description
  is correct.
- **Inventory:** `git grep RequestCpu.BudgetMs` finds 12 assertions in the 5 specs (DraftPreview 39/63, DraftSave 65,
  Proposal 122, Step 62/63/77/90, Source 65/66/84/130). Every probe uses `SameHashNames.sameHash(RequestCpu.Probe)`, so
  "a HashMap of the probe's own names" is the same set of names for all 12. DraftSave has no warm-up (lines 56-66), so
  D4 is grounded.
- **Planning figures, checked against the raw files in scratch `measure/`:**
  - b (TmpBaselineProbeSpec). HashMap@16000 had minima of 530 ms (b-run1, runs 530/540/540) and 560 ms (b-run2).
    HashSet 520 and 550, VectorMap 1400 and 1500, `keys ++ empty` 1020 and 1080, HashMap@32000 2020 and 2170. The
    JsonParser bodies cost 0-30 ms. Every figure the design quotes matches.
  - g (g-run1 and g-run2 against b = 530). Draft save mins 270/250 give 0.51/0.47. Analyze-proposal 210/170 give
    0.40/0.32. Preview step config 190/180 give 0.36/0.34. Frame row 0.21/0.26, headers 0.25, schema edit 0.23/0.15,
    targets 0.13/0.19, parameters 0.17, static 0.15/0.13, rename keys 0.09/0.11, pipeline create 0.08/0.11, GET
    0.08-0.09. All of these match. One caveat: b and g come from **different JVM runs** (g at 04:38-04:39, b at
    04:40-04:41). These are cross-run ratios, not the same-run ratios the design will assert.
  - r (r-*.txt). Draft save 18110 (34 b), analyze 5560 (10.5), rename keys 4300 (8.1), pipeline create 2970 (5.6),
    headers 2690 (5.1), preview step config 1920 (3.6), GET 1590/1640/1610 (3.0). These match. The five unreached
    probes (targets, parameters, frame row, static, schema edit) failed on a status assertion before their `MEASURED`
    line, which is also correct.
  - I could not verify from the files that the "prefix" tree was at c7a0af5c9. The r-*.txt files print only the path
    `scratch/HEL-2248/prefix/`, and that worktree has since been removed (it is not in `git worktree list`). The
    behaviour in the output (no refusals, 200/201 where the tests expect 400/422) is consistent with HEL-2221's parent.
    `git rev-parse 44937da21^` is c7a0af5c9.
- **Arithmetic:** sqrt(0.51 x 3.0) = 1.24, so F = 1.2 is near the geometric middle. 1.2/0.51 = 2.35 and 3.0/1.2 =
  2.5. The cost of 12 x 3 x 0.55 s is about 20 s, and 10 shared series come to about 17 s. These are correct.
- **Round 1 change requests:**
  - CR1 (measure first): addressed. b and g were measured, and the D2 gate rests on those numbers.
  - CR2 (a red that represents the pre-fix cost): addressed. R1 runs the new assertions on the real pre-fix tree with
    a 2xF margin.
  - CR3 (cost, CI deadline): addressed in Risks and D6.
  - CR4 (meter and placement): addressed in D1, which uses the same process-CPU meter in interleaved back-to-back pairs
    inside one test, with the figures printed on throw.
  - CR5 (per-probe mutation mapping): only partly addressed. Each probe is mapped to a class of mutation (M2, M3 or
    "slow refusal"), but the slow refusal's content is named for only two of its nine probes. With F = 1.2 that gap is
    no longer cosmetic (see CR2 below).
- **Canonical spec:** `openspec/specs/request-name-limits/spec.md:54` and `:60` say "using far less CPU than building a
  hashed map of those names (the ticket's 0.9 s)".

### Verdict: REFUTE

The direction is sound and the planning numbers are real. Two problems remain. The bar the design picked contradicts
both its own proposal and the canonical spec. And for most probes, the per-probe red (R2) cannot work at that bar
unless the plan says more. Both are cheap to fix at the plan stage and expensive to discover in execution.

### Change Requests

1. **Reconcile F = 1.2 with the proposal and the spec, and state the blind spot it opens.**
   - The proposal says each probe asserts "a fixed fraction of that baseline or less, which is what
     `request-name-limits` already states ('far less CPU than building a hashed map')", and it lists "Modified
     Capabilities: None".
   - D2 sets F = 1.2. That allows a request to cost **more** than one hashed map. It is not a fraction, and it is not
     "far less". The proposal and the design contradict each other, and the tests would assert something weaker than
     spec.md:54/60.
   - The consequence is concrete. Code that still builds **one** hashed map or set of the names on the request path
     stays under F = 1.2 on every probe whose green g is below about 0.2. That is HEL-2221's own "Defects found while
     measuring" class: the stray `Set ++ Set` measured at 630 ms. On these planning figures, g + 1 <= 1.2 for rename
     keys (0.09-0.11), rename targets (0.13-0.19), pipeline create (0.08-0.11), the stored-config GET (0.08-0.09),
     source parameters (0.17), static columns (0.13-0.15) and schema edit (0.15-0.23). Frame row (0.21-0.26) and
     headers (0.25) sit within about 5% of the bar.
   - Choose one of the following and write it into the design:
     - (a) A bar below one hashed map, for example F around 0.8. That is spec-faithful, and a single reintroduced
       hashed map turns every probe red (1 + g > 0.8). Revise D2's margin rule to one the numbers reach (at 0.8 the
       green margin is 0.8/0.51 = 1.57x on draft save and the red margin is >= 3.75x). Argue the green margin from the
       fact that the ratio cancels runner speed, with the loaded run (D6) and CI ratios (CR3) as evidence.
     - (b) Keep F = 1.2, add a `request-name-limits` spec delta that rewords both scenarios to what is actually
       asserted, and record the single-hashed-map blind spot under Risks as accepted. That weakens a canonical
       requirement inside a test-reliability ticket, so it needs an owner ruling (raise the escalation; do not
       self-approve).
   - Either way, fix the proposal's "fixed fraction ... already states" sentence and its "Modified Capabilities" line
     to match the design.

2. **Give R2 a per-probe mutation table with the predicted ratio, and make it feasible at the chosen F.**
   - With one interleaved HashMap baseline, a slow refusal that first builds k hashed structures of cost c (in units
     of b) predicts a ratio of about g + sum(k x c). The measured costs are HashMap/HashSet about 1.0, `keys ++ empty`
     about 1.9-2.0, and VectorMap about 2.6-2.7.
   - At F = 1.2, a single-HashMap slow refusal predicts **green** on the seven probes listed in CR1. The design gives
     the slow-refusal content for only draft save (one `groupBy`, which predicts about 1.5, red by 1.25x) and schema
     edit (two `groupBy`, about 2.2). For rename keys, rename targets, pipeline create, static columns, frame row,
     preview step config and analyze-proposal, it says only "the hashed structures the pre-fix path built there",
     which the executor must rediscover. The "reported, not reworded" exit then fires predictably rather than as a
     surprise.
   - Revise D5 to include a table with one row per probe: the probe, the mutation (M2 / M3 / slow refusal with its
     exact structures and count, citing the pre-fix line it restores), the predicted ratio from the arithmetic above,
     and the predicted margin over F.
   - Every row must predict red with a stated minimum margin (for example >= 1.25 x F), or else carry a named
     alternative.
   - If CR1 chooses (a), a one-HashMap slow refusal on every refusal probe already predicts red, and the table becomes
     simple. That is a point in its favour.

3. **Give "passes reliably on CI" an acceptance signal.**
   - D2's green criterion (worst green <= F/2) is checked only on idle and loaded local runs (task 2.9). D6 only copies
     the CI `MEASURED` ratios into measurements.md, and it has no threshold and no exit.
   - The ticket exists because CI behaves differently from this machine, and the claim that a same-run ratio cancels
     runner inflation is so far unmeasured on CI. The request side runs on pool and GC threads, while the baseline is
     one thread of `String.equals`.
   - Apply the same green criterion to every CI attempt's ratios, with the same stop-and-escalate exit.
   - Add a task for the D6 CI recording (at least two attempts, plus the backend legs' wall time before and after). It
     is in the design but missing from tasks.md, which ends at 2.12.

### Non-blocking notes

- The Planner Notes cite "Task 2.13" for the HEL-2249 package runs. That task is 2.12 in tasks.md.
- In R1, have the runner output itself prove the tree: print `git -C <prefix> rev-parse HEAD` into the same saved
  `.txt` file. The planning r-*.txt files show only a path, and their worktree is gone.
- The planning g/b ratios are cross-run. The first same-run figures will come from task 2.8. If they differ much from
  0.08-0.51, re-run the D2 arithmetic before task 2.9 rather than after.
- Draft save's pre-fix 34 b comes from writing 16,000 steps (it was not refused), not from hashing. It is a valid
  red, but in mutations.md say that its red margin measures a different cost.
- HEL-2249: from reading the code, I agree that `RequestCpu` and `SameHashNames` are stateless, so I see no shared
  cause.
