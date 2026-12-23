## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 4f50199c2b88e85197c31e4825711aa8fe3b555a (change dir untracked: ticket.md, proposal.md, design.md, tasks.md).

### What I verified (with evidence)

- `RequestCpu.scala` (52 lines): `BudgetMs = 600.0`; `best` = min of three `millis` runs; `millis` reads
  `OperatingSystemMXBean.getProcessCpuTime` (whole process). The driver's claim holds.
- `git grep RequestCpu.BudgetMs` in backend/src/test: 12 assertions in the five specs the ticket names. DraftSave 1
  (line 65), DraftPreview 2 (39, 63), Proposal 1 (122), Step 4 (62, 63, 77, 90), Source 4 (65, 66, 84, 130).
  `RequestNameLimitsSpec` uses only `RequestCpu.jsonObject`. The design's inventory is correct.
- `DraftSaveSameHashSpec` has no warm-up before its `best`. The other probes send a same-size plain-name warm-up. D4 is
  grounded.
- `SameHashNames.sameHash(16000)` gives 32-character `Aa`/`BB` strings that all share one hash code. Every insert
  into a Scala hashed collection scans one collision node, so the cost is about n²/2 = 128M `String.equals` calls.
- HEL-2221 measurements.md: the fixed requests cost 40 to 540 ms locally (DraftSave 240 to 540 ms, best 240 ms;
  analyze-proposal 270 to 400 ms; pipeline create 180 ms; source headers 200 ms; frame row 190 ms). The unfixed code
  cost 1.7 to 5.5 s. The same file also measures ONE hashed structure of these names directly: "probe:
  `tooManySameHash(keys ++ empty)` 630 ms" (a hashed set of the 16,000 header names).
- HEL-2221 mutations.md: M2 (readStringMap TreeMap off) measured 1120 / 920 ms against green 200 / 120 ms. M3
  (stringMap TreeMap off) measured 1860 ms against green 40 ms.
- `CpuTime.aboutAsFastAs` is a thread-CPU factor-plus-floor comparison, so the precedent claim is accurate.

### Analysis: the D1/D2/D5 combination is very likely infeasible as written

Let b be the baseline (the CPU of one hashed map of the 16,000 names) and g the green ratio, request ÷ b.

1. **M-A cannot clear D2 unless g ≤ 1/3.** M-A is "keep the refusal, but build a hashed map of the names first". That
   adds about one baseline to the request, so its red ratio is about (g·b + b)/b = 1 + g. D2 needs red ≥ 2F and green
   g ≤ F/2, so 1 + g ≥ 4g, which gives **g ≤ 1/3**. That holds for any F, a per-probe F included. With the proposed
   F = 1/3 it is stricter still: g ≤ 1/6. The design does not state this, and its "per-probe fraction" escape hatch
   does not help.
2. **HEL-2221's archived numbers already break that bound.** With b ≈ 630 ms (the one directly measured hashed
   structure of these names), DraftSave's green ratio is 240/630 ≈ 0.38 at best and 540/630 ≈ 0.86 at worst. The
   2 MB-body probes (analyze-proposal 270 to 400 ms) and several others (headers 200, pipeline create 180, frame row
   190, about 0.29 to 0.32) sit at or past 1/3 even before CI noise. The fixed cost of these requests is mostly the
   2 MB body parse and the route's own work. That cost does not scale with the hashing, and it is the same order as
   one hashed map. So the ratio is far less separated than the design assumes. The probe that started this ticket
   (DraftSave) is the one most clearly outside the feasible region.
3. The planner self-approved D1 without measuring b, and b is the one number the whole direction rests on. A 10-minute
   probe settles it, and it is cheaper than a full execution cycle that ends in the D2 escalation.

So the direction may still be right: a same-run baseline really is more load-robust than a fixed 600 ms, because
runner inflation scales both sides. But the red side and the margin rule have to be redesigned around real numbers
before execution.

### Verdict: REFUTE

### Change Requests

1. **Add a measure-first task before 1.2, and gate the direction on it.** Measure b on this machine with the same
   meter as the request (process CPU via `RequestCpu.millis`), min of 3, for an immutable `HashMap` of
   `SameHashNames.sameHash(16000)`, and also for whatever structure D1/task 1.1 finds on each path (VectorMap index,
   HashSet, `Set ++ Set`). Record g for all 12 probes from a green run of the current specs, which already print
   `MEASURED`. Put both in measurements.md and add the feasibility arithmetic: with M-A as the red, D2 needs
   g ≤ 1/3. If any probe fails it, choose a remedy in the design (see CR2) before writing helper code. Do not
   discover this in task 2.9.
2. **Redefine the red so it represents the pre-HEL-2221 cost per path, and pick a bar that separates from it.** As
   written, M-A injects exactly one baseline, so red ≈ 1 + g. That is a lower bound on the real pre-fix cost (1.7 to
   5.5 s, about 3 to 9 times b). It is too weak to give a 2x margin when g is 0.3 to 0.9. Revise D1/D5 to use one of
   the following, or something equally grounded:
   (a) The mutation reproduces the structures the pre-fix path actually built: their kind and count, from task 1.1 and
   HEL-2221's "Defects found while measuring", for example `Set ++ Set` plus a VectorMap index. D2 is then checked
   against that red.
   (b) Make the bar absolute in baseline units but lower on the green side by subtracting a same-run control of the
   non-hashing fixed cost. For example, measure `JsonParser` of the same body text interleaved with the request. Note
   the added noise of a difference.
   (c) State per probe that the bar is "request < b" (F about 1) with the margin argued from the real pre-fix ratio,
   and justify why a 2x margin on M-A is not required.
   Whichever is chosen, D2's rule must be one the arithmetic in CR1 shows is reachable. Keep the "stop and escalate if
   no fraction works" exit.
3. **Fix the CPU-cost estimate in Risks, and check it against the backend CI deadline.** The text says "three
   baseline runs, 1 to 3 s each: about 10 s added across the five specs". There are 12 interleaved probes, so that is
   12 × 3 × 1 to 3 s = 36 to 108 s locally, and up to about 3x that on CI. The lane brief (C11) says backend legs run
   near ci-sbt's 720 s deadline, and PR legs have less headroom. Either share one interleaved baseline per test (the
   Step and Source tests that run two probes back to back), cut the baseline cost (one map per pair, not per run), or
   measure the added time. In every case, record the backend-leg wall time before and after on PR CI in
   measurements.md.
4. **Pin the baseline's meter and placement in D1.** State that the baseline is measured with the same
   process-CPU meter as the request (`RequestCpu.millis`, not `CpuTime`'s thread CPU). The request's CPU runs on
   pool threads plus GC threads, and only a common meter shares the same noise sources. State that the
   baseline/request pairs run back to back inside one test, with no request between them. Right now "e.g.
   `farBelowHashedMap`" leaves both open.
5. **Disambiguate M-B against the probes it covers.** design.md D5 and tasks 2.2 give M-B as "for the stored-config
   GET and decode probes". HEL-2221 shows two different TreeMap branches with different probes. M2
   (`RequestNameLimits.readStringMap`) turned the source headers/parameters probe red. M3 (`StepCodecUtil.stringMap`)
   turned the stored-config GET red. Name both mutations. Map each of the 12 probes to the mutation(s) expected to
   turn its CPU assertion red. Add a table row in mutations.md for every probe, so that "every changed assertion
   shown red" (AC2) can be checked line by line.

### Non-blocking notes

- Task 2.3 (specs on c7a0af5c9, which is verified as HEL-2221's parent): several probes on the pre-fix code fail at
  the status assertion before any ratio is computed, as HEL-2221's "red" rows did. That is supplementary evidence, not
  CPU-assertion red. Say so in mutations.md rather than counting it toward AC2.
- D6 rests the "passes reliably on CI" AC on one PR CI run. Consider recording the `MEASURED` ratios from at least
  two CI attempts (a merge-from-main push gives a second for free).
- Print the ratio and both minima in the `withClue`, as `CpuTime.aboutAsFastAs` does, so a CI failure is
  self-diagnosing.
- HEL-2249: `RequestCpu` and `SameHashNames` are stateless objects, as read. I see no shared-state cause. Task 2.13 is
  the right place to confirm it.
