## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD e7acd522a12a0f1c58f791158a48349b845ef7ae (change dir untracked). Scratch:
`/home/matt/Development/helio/.concertino/scratch/HEL-2074/skeptic-design-2/`. I did not use round 1's narrative as
evidence. I reused its downloaded artifacts in `.../scratch/HEL-2074/skeptic-design/<runId>` only as raw data and
recomputed everything from them.

### What I verified (with evidence)

- **Spawn guard:** `READY ambient=/home/matt/Development/helio branch=task/regenerate-e2e-shard-weights/HEL-2074`.
- **Round 1 CR3 (spec list) is addressed.** `git diff --name-status e1b5d362b HEAD -- e2e` shows 13 added specs:
  3 hel2033, 5 hel2034, 2 hel2035, and one each of hel2047, hel2048 and hel2064. That matches design Context. The diff
  also shows three modified specs (hel1574, hel2010, hel2028), and each already has a row in `shard-weights.tsv`.
  `e1b5d362b` is HEL-2067's regeneration (the last commit that touched the tsv).
- **Round 1 CR2 (replacement rule) is addressed.** `scripts/e2e-shard/reports.mjs:13-25` rejects a run unless it has
  exactly the expected report count, and rejects any report with `unexpected > 0` or `flaky > 0`. D1 now names this
  check, replaces a run that `weights` rejects, and records which attempt was kept for duplicate artifacts.
- **D2 matches the code.** `attribute.mjs:85-90`: "Files absent from a run skip it", median of the samples, min 1.
- **The README matches D4/task 2.5.** `e2e/README.md:143-146` gives `weights <dirs> > e2e/shard-weights.tsv`, "never by
  hand", and `--list` from `npx playwright test --list --reporter=json --project=dev`. The selftest is
  `npm run check:e2e-shard:selftest` = `node scripts/e2e-shard.selftest.mjs`, so task 3.1 is correct.
- **The run candidates are confirmed** (`gh run list --branch main --workflow ci.yml`): 48741413898 (e7acd522a,
  attempt 2, in progress). Below it are 48733750326, 48723777012, 48699523617 and 48693336002, all success. Next older
  is 48683549612 (success); 48654850657 was cancelled. In attempt 1 of 48741413898, `e2e (6)` failed. Its attempt-2
  `e2e (6)` is in progress right now, so a second `playwright-json-shard-6` artifact will appear.
- **D6 is correct.** The `outputKind` description at `schemas/panels/panel.schema.json:49-53` matches the sentence:
  read-time only, live resolvable Output panels, every admitted caller, omitted elsewhere, never persisted.
  e7acd522a touches `PanelProtocol.scala` and `PublicPanelListResolver.scala` as task 1.1 lists. The CLAUDE.md entry
  is at line 164.
- **Round 1 CR1 (operational D5) is only nominally addressed, and the result contradicts itself. I measured this:**
  - Job durations of the e2e legs (`gh api .../runs/<id>/jobs?filter=latest`):

    | Run | Mean leg | Max leg |
    | --- | --- | --- |
    | 48733750326 | 19.8 | 23.3 |
    | 48723777012 | 21.6 | 24.9 |
    | 48699523617 | 18.4 | 24.8 |
    | 48693336002 | 18.8 | 22.8 |
    | 48683549612 | 17.7 | 19.7 |

  - Summed test duration divided by Playwright wall gives R = 1.97-1.98 on all five runs
    (`skeptic-design-2/sum.mjs`).
  - I ran `node scripts/e2e-shard.mjs weights` over those five runs into scratch only (`skeptic-design-2/est.tsv`,
    exit 0). That run gave 234 rows, sum 15,580 s and a mean leg of 1,947 s.
  - D5's own formula is weight / R / 60 + max overhead (3.6). It predicts a **mean leg of 20.1 min**, which exceeds
    D5's "predicted mean > 19 min → escalate (do not proceed)". With the mean overhead (~3.2) instead, it is 19.7,
    which still trips.
  - If 48741413898 replaces 48683549612 (the lightest run), the prediction rises further.
  - The predicted max is at least the mean, so the "> 21" clause will almost certainly trip as well.

### Verdict: REFUTE

Everything else is now sound. The one remaining problem is that the design's own pre-PR gate is calibrated to fire on
the data already in hand. As written, the executor regenerates the table and then must stop and not open a PR. The
regeneration helps whatever the capacity question turns out to be: it removes the defaulted specs and the skew. Yet
main keeps hitting the 25-min timeout while that fix sits unshipped. Goals ("slowest leg <= 21 min") and D5's
thresholds ask for something a regeneration cannot deliver at a measured mean of about 20 min. The design should
settle that now, while it is cheap, not after a full execution cycle.

### Change Requests

1. **Recalibrate D5 and Goals against the measured capacity (design.md Goals and D5, tasks.md 2.8 and 3.2).** Record
   the pre-execution estimate in design.md: a predicted mean leg of about 20 min from the five green runs above, so
   regeneration cannot reach a 21-min max. Then pick one of these two options and state it:
   - (a) Set thresholds that a balanced regeneration can meet, still well under 25. For example, the predicted max
     must be <= 22.5 min before the PR. In PR CI, the slowest leg must be <= 22.5 min, with one rerun as a second
     sample in the 22.5-25 band. Remove the "mean > 19 → do not proceed" stop, or set it above the measured mean.
     Raise the remaining capacity (a mean leg of about 20 min, which only a leg-count or timeout change can fix and
     which is a non-goal here) as a follow-up triage escalation. Do not block the PR on it.
   - (b) If the orchestrator does not want to pick the bar, escalate to the owner before execution. The question is
     whether legs of about 20-22 min count as "well under 25", or whether the scope widens. Include the numbers above.

   Either way, no trigger may be certain to fire on current data, and the threshold rationale must cite measured
   numbers.

### Non-blocking notes

- 48741413898 will carry duplicate `playwright-json-shard-6` artifacts: attempt 1 failed and attempt 2 is running.
  Round 1 observed `gh run download` keeping the later attempt. If the kept report is attempt 1's failing one,
  `weights` rejects the run, and hel2048 loses its only sample even though a valid attempt-2 report exists. In that
  case, prefer fetching the attempt-2 artifact by id (`gh api repos/.../actions/artifacts/<id>/zip`) over dropping the
  run, and record it.
- D3's "poll ~40 min inside the turn" must stay within C5 (foreground calls <= 600 s, no background run past the
  timeout). Use repeated bounded `gh run view` calls.
- tasks.md has an empty `## Standing Constraints` heading. Task 2.4 does not say where list.json goes; per C13 it
  belongs in scratch.
- e7acd522a includes `PanelListUndecodableKindSpec`. Task 1.1 should confirm whether a stored kind that cannot be
  decoded is also omitted, and the sentence should say "resolvable" accordingly.
