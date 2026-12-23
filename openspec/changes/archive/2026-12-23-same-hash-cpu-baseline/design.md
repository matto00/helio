## Context

`RequestCpu` (backend/src/test/scala/com/helio/testsupport/RequestCpu.scala) measures whole-process CPU
(`OperatingSystemMXBean.getProcessCpuTime`) around one request; `best` keeps the minimum of three runs. Twelve
assertions in five specs compare that minimum with `BudgetMs = 600.0`: DraftSave (1), DraftPreview (2: step config,
frame row), Proposal (1: analyze-proposal), Step (4: rename keys, rename targets, pipeline create, GET of a stored
config) and Source (4: headers, parameters, static columns, schema edit). Suites run serially inside a forked JVM, but
CI runs two forked JVMs at once on 4 vCPUs, so CPU time per unit of work moves with runner and neighbour load (PR #1567:
1350/890/710 ms on the draft-save probe). The canonical `request-name-limits` scenarios define the bar against a
baseline: "far less CPU than building a hashed map of those names".

**Planning measurements** (this machine, other lanes running; raw output in the main checkout's
`.concertino/scratch/HEL-2248/measure/`, to be copied into this change as `.txt`):
- b = one immutable `HashMap` keyed by `SameHashNames.sameHash(16000)`, process CPU, min of 3: 530 and 560 ms (two
  runs). HashSet 520-550, VectorMap 1400-1500, `keys ++ empty` 1020-1080, HashMap at 32,000 names 2020-2170 (quadratic).
- Green g = request / b, min of 3, two runs: draft save 0.47-0.51, analyze-proposal 0.32-0.40, preview step config
  0.34-0.36, every other probe 0.08-0.26. First runs reach 2-3x the minimum (JIT, background work).
- Pre-HEL-2221 cost r (detached tree at c7a0af5c9, HEL-2221's parent, current specs copied in), r / b: draft save 34
  (not refused; writes 16,000 steps), analyze-proposal 10.5, rename keys 8.1, pipeline create 5.6, source headers 5.1,
  preview step config 3.6, stored-config GET 3.0. Five probes (rename targets, source parameters, frame row, static
  columns, schema edit) were not reached: an earlier assertion in the same test failed first.
- `JsonParser` of a 0.6 to 3 MB probe body costs about 10 ms: body parsing is not the fixed cost, so a parse control
  (subtracting it) would change nothing.
- The meter resolves 10 ms.

## Goals / Non-Goals

**Goals:** every `RequestCpu.BudgetMs` assertion becomes independent of runner speed and neighbour load, stays red on
the pre-HEL-2221 code by a margin of 2x or more, and is shown red per probe by a recorded mutation.

**Non-Goals:** production code limits or refusals; HEL-2249; HEL-2212's `CpuTime` specs; growing any file past ~400 lines.

## Decisions

**D1. Baseline = one immutable `HashMap` of the probe's own names, same meter, same test, interleaved.** A helper in
`RequestCpu` (named `belowHashedMap` or similar) runs three back-to-back pairs inside the one test: baseline (build the
`HashMap`, the result consumed so it is not elided) then the request, with no other request between them. Both sides
are measured with `RequestCpu.millis` (process CPU, not `CpuTime`'s thread CPU), because the request runs on pool and
GC threads and only a common meter shares the same noise. It asserts `min(request) <= Fraction * min(baseline)` and
prints both minima, the ratio and the allowance in the `withClue` and as a `MEASURED` line; the figures are printed
even when the request's own assertion throws, so a red run still carries its ratio. One `HashMap` is the structure
the spec names and the cheapest pre-fix structure measured (VectorMap and `Set ++ Set` cost 2-3x more).

**D2. Fraction = 0.8, one value for all twelve probes: the request must cost less than one hashed map of its names.**
Below 1 on purpose: code that still builds even one hashed map of the names (the stray `Set ++ Set` class HEL-2221
found) costs at least 1 + g baselines and fails on every probe, which is the spec's "far less CPU than building a
hashed map". Margins from the planning figures: green 0.8 / 0.51 = 1.57x at the worst probe (draft save; 2x or more on
eleven of twelve, analyze-proposal at exactly 2x); one stray map (1 + g >= 1.08) 1.35x over the bar; the pre-fix code (r / b >= 3.0) 3.75x. The green
headroom is below 2x for draft save and analyze-proposal; that is acceptable because both sides of the ratio are
measured back to back under the same load, so runner inflation (the 2-3x seen on CI) cancels, and what remains is the
run-to-run spread of a minimum of three (10 to 20 % in the planning runs). Acceptance rule (task 2.9 and every CI
attempt, task 2.13): every green ratio, idle, loaded or CI, is at most 0.6 (the bar less a quarter); every R2 mutation
ratio is above 0.8 with the CPU assertion itself red; every R1 pre-fix ratio is at least 1.6 (2x the bar). A probe
that misses any of these stops the run with an escalation; the bar is never moved to fit.

D2 table (expected values from the planning figures; the executor records the measured ones in mutations.md):

| Probe | green g | R2 mutation on the current code (refusal kept) | expected R2 ratio | R1 pre-fix r/b |
| -- | -- | -- | -- | -- |
| draft save | 0.47-0.51 | one hashed map of the client ids before `DraftCallerNames.check` in `DraftDiff.plan` | >= 1.47 | 34 (writes the steps) |
| analyze-proposal | 0.32-0.40 | one hashed map of the client ids before `ProposalClientIds.checkAnalyze` | >= 1.32 | 10.5 |
| preview step config | 0.34-0.36 | one hashed map of the config keys before the decoder's `jsonProblem` check | >= 1.34 | 3.6 |
| preview frame row | 0.21-0.26 | one hashed map of a row's keys before `frameKeysProblem` | >= 1.21 | to measure (R1) |
| rename keys | 0.09-0.11 | one hashed map of the keys before `RequestNameLimits.rawProblem` | >= 1.09 | 8.1 |
| rename targets | 0.13-0.19 | one hashed map of the targets before the same check | >= 1.13 | to measure (R1) |
| pipeline create | 0.08-0.11 | one hashed map of the ids before the check in `PipelineCreatePreflight.run` | >= 1.08 | 5.6 |
| stored-config GET | 0.08-0.09 | M3 (`StepCodecUtil.stringMap` TreeMap branch off) | about 3 (HEL-2221: 1860 ms) | 3.0 |
| source headers | 0.25 | M2 (`RequestNameLimits.readStringMap` TreeMap branch off) | about 2 (HEL-2221: 1120 ms) | 5.1 |
| source parameters | 0.17 | M2 | about 2 (HEL-2221: 920 ms) | to measure (R1) |
| static columns | 0.13-0.15 | one hashed map of the columns before the `validateStatic` check | >= 1.13 | none: the pre-fix create path builds no hashed map of the names (measured 0.55; R2 only, see D5) |
| schema edit | 0.15-0.23 | one hashed map of the fields before the schema-edit check (pre-fix built two `groupBy`) | >= 1.15 | to measure (R1) |

The executor finds each exact site by reading; "one hashed map" is an immutable `HashMap` of the probe's names, the
same structure as the baseline, consumed so it is not elided. Draft save's pre-fix ratio (34) mostly comes from
writing 16,000 steps (it was never refused), not from hashing alone.

**D3. Alternatives rejected.** (a) A higher fixed number: CI's 2-3x inflation of the green side already overlaps the
pre-fix floor (1.6 s), so no number keeps a margin on both. (b) Ratio to an ordinary-name request of the same size:
it is not refused and does different work (a draft save of 16,000 new steps writes them all). (c) Subtracting a parse
control: the parse is about 10 ms (measured). (d) 32,000 names: halves g but quadruples b (2 s a run, about 70 s more
locally, more on CI). (e) Counting work: the cost sits in `String.equals` inside library collections; counting it
needs production instrumentation, which this ticket must not add.

**D4. DraftSaveSameHashSpec gets a warm-up**, as its siblings have: one same-size refused request first (idempotent,
writes nothing), so JIT and class loading leave the figure (its first runs measured 620 and 760 ms against a 250 ms
minimum).

**D5. Red evidence, two kinds, per probe (mutations.md has one row per probe).**
- R1, the guard's target: the new specs on the pre-HEL-2221 code (`git worktree add --detach` at c7a0af5c9, the
  changed test files copied in). Every one of the twelve probes must reach its request and print its ratio there; for
  the five blocked by an earlier assertion, a temporary copy of that test with the earlier assertions skipped is run
  (not committed; its diff is recorded). Each ratio must be >= 2 x Fraction. The saved output starts with the tree's
  `git rev-parse HEAD`, printed by the same command. Planning ratios came from separate JVM runs (baseline and request
  apart); only the same-run ratios printed by the helper count for D2. A probe whose pre-fix request answers
  another status (draft save, analyze-proposal answered 200) still counts, because the figures are printed before the
  status assertion throws; mutations.md says which assertion went red.
- Exception (driver ruling `keep-with-r2-only`, after measurement): the static dataset create probe is not red on the
  pre-fix code by CPU. On c7a0af5c9, `POST /api/data-sources` with 16,000 same-hash columns answers 201 Created in 330 ms
  (ratio 0.55); the quadratic cost for static columns arrives later, when the dataset is run. Its R1 red is the status
  assertion (201 instead of 400); its CPU assertion is proved red by R2 only. The other eleven probes keep their R1
  ratios of 2.77 or more against the floor of 1.6.
- R2, one mutation on the current code per probe, as in the D2 table, recorded before and after, reverted: M2 or M3
  where a TreeMap branch is the fix, otherwise a "slow refusal" that keeps the refusal but first builds one hashed map
  of the names (the smallest pre-fix structure), so the CPU assertion itself goes red. The executor verifies each row
  by running it; a row that does not turn the CPU assertion red is reported, not reworded.

**D6. Load evidence.** Each changed spec is run idle and while a second forked sbt JVM runs a CPU-heavy backend spec
(nice -n 19, two JVMs total, stopped by exact PID). On PR CI the `MEASURED` ratios of at least two attempts (the first
run and the merge-from-main push) and the backend legs' wall time before and after are copied into measurements.md
(figures only), and each attempt is checked against D2's green rule (every ratio at most 0.6). A CI ratio above 0.6
is an escalation before merge, even when the test passed.

## Risks / Trade-offs

- Cost: three baselines per probe at about 0.55 s, 12 probes, is about 20 s of CPU locally; each probe keeps its own series (a request between the baseline and the
  request would break D1), so no series is shared. On CI up to about 3x that, spread over the backend legs; the legs' wall time is recorded (D6) against ci-sbt's
  720 s deadline.
- b moves between machines (HEL-2221 measured `keys ++ empty` at 630 ms, here 1020-1080): this is the point of a same-run
  baseline, and why no absolute number is asserted.
- 10 ms meter resolution makes the 40-60 ms probes noisy as ratios; they sit 5x or more below the bar.
- A GC pause can inflate one baseline run; the minimum of three covers it.

## Planner Notes

- Self-approved: D1/D2 (ticket option 1, the spec's own wording); no dependency, API or scope change.
- HEL-2249: `RequestCpu` and `SameHashNames` hold no mutable state (read by the skeptic and the executor); no shared
  cause seen. Task 2.12 confirms by running the packages.
- Round 2 (skeptic-design-2): the bar is 0.8, not 1.2, so a stray hashed map fails on every probe and the spec
  scenarios stand unchanged; no spec delta, no owner ruling needed.
- Lanes HEL-564 and HEL-2238 do not touch these files.
