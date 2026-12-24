## Skeptic Report — design gate (round 4, skeptic-design-4.md)

Reviewed: HEAD a239364d3 plus the uncommitted edits to `design.md` and `tasks.md`. No sbt run; I read the code, the
committed evidence and the raw logs in `.concertino/scratch/HEL-2251/`.

### What I verified (with evidence)

- **Round 3, change request 1 is addressed.** Decision 4 and task 4.4 now keep the 5-of-5 red labelled with a239364d3
  and the 2 s scale, expect the setup mutation to stay green at 4 s, judge it by C2, and say the suite would not catch
  it. The raise-removed mutation is still a real red. The first create in each of the 16 raw margin logs is
  2454-3360 ms: under 4000, over half of it, as the plan says.
- **Round 3, change request 2 is addressed.** Decision 3 now says the slow run's split is UNKNOWN, every one of the 16
  re-measurement runs is instrumented, and the outcomes (attributed, wait or lock, not reproduced, margin short) each
  have an action. The last forbids more widening.
- **The slow run is real.** `margin-cpu0-2.log` l.1035: ex1 elapsed 5654 ms with a 4 s model, 1654 ms over.
- **The rescale is consistent with the spec file.** ex1 4 < 6 < 10; allowances 4 s before the raise and 4 s after the
  model delay, so 1507 and 1654 are under half. ex2/ex3 model 12 s against a 10 s timeout; ex2 bounds 9500-12000; ex4
  model 8 s, bounds 3500-5500. Each keeps its old offset. With the raise removed, ex1 is cut at 4 s, before the 6 s
  reply. A raise leaking to `/ask` gives a 200 at 8 s, so ex4 still goes red. The 30 s idle-timeout and client awaits,
  the 20 s setup timeout and `awaitLanded`'s 20 polls all still fit.
- **The rescale does not replace the fix.** `newConversation`, `awaitLanded` and priming stay on the 20 s setup binding.
- **Acceptance criteria** each have a task: 1 (1.3-1.5, 3.4), 2 (2.1), 3 (3.1), 4 (4.1, 4.4), 5 (4.2, 4.4), 6 (4.5).

### Verdict: CONFIRM

### Non-blocking notes (for the executor to apply during 3.4/3.5)

1. `design.md` Non-Goals still lists "raising the 2 s budget the spec measures", which the third remedy now does.
   Decision 3 plainly overrides it, so nobody would build the wrong thing, but correct the line in the same edit. Also
   update "No remedy in Decision 3 reaches it" when the verdict table is replaced.
2. Process CPU time alone does not separate "runnable but waiting for a CPU" from "waiting on the database": both show
   low CPU against wall time. Also log run-queue delay for the fork (`/proc/<pid>/task/*/schedstat`, second field) at
   receipt and at the raise. A wait on the embedded Postgres can itself be CPU starvation, because it shares CPU `0`. If
   a slow run's split cannot tell these apart, treat it as unattributed and escalate; do not call it starvation.
3. "704 and 822 ms, spent on request handling on a starved core" is also not split yet: 8 of those runs log only server
   receipt and GC, the others no server receipt. Replace it with the new measured split.
4. If the outcome is "not reproduced", the PR body must say so too, since ticket criterion 1 asks where the time goes.
5. 3.5: point `green-and-mutation-ratios.txt`, `files-modified.md` and `design.md` at the moved files' new paths. The
   4.4 green run needs only the ratio file plus a raw output in the evidence directory, not another 500 KB in the diff.
