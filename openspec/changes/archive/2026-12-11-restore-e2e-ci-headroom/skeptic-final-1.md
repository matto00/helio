## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed head: `b016bdca8229fc214e48b2f20ca395c5e41eecbe`. Review base resolved live with `resolve-review-base.sh`:
`f9aafc47f890c1d615fb92e3d31f62ce626b7114`. Scratch for this review: `.concertino/scratch/HEL-2087/skeptic/`.

### What I verified (with evidence)

- **Owner rulings.** `.concertino/runs/HEL-2087/events.jsonl` line 6: `escalation.answered` `answer: legs-12`,
  `answer_source: human`. Line 20: `answer: accept`, escalation id `HEL-2087-1797036005442-7d44c3`, `answer_source: human`,
  t=1797039239100 (2026-12-12 01:33:59 UTC). The "2026-12-12" date in measurements.md, the spec delta and the PR body
  is correct in UTC.
- **Code diff** (`git diff f9aafc47f...HEAD`, 6 files outside `openspec/`). `ci.yml` e2e `matrix.shard` is [1..12],
  `max-parallel: 12`, `timeout-minutes: 25` is unchanged. `DEFAULT_E2E_LEGS = 12`. Comments are updated in
  `playwright.config.ts`, `e2e/README.md` and `MISTAKES.md`. No spec file under `e2e/*.spec.ts` or `e2e/support`, and
  nothing in `.github/actions`, changed. No frontend or frontend-jest job was edited.
- **Selftest guard.** `npm run check:e2e-shard:selftest`: exit 0, 28 `ok` lines, including "default leg count equals
  the ci.yml e2e matrix length". The red evidence (`red-selftest-matrix.txt`) shows the guard failing with
  `12 !== 8` when only the matrix was changed.
- **Weights reproduce.** I ran `node scripts/e2e-shard.mjs weights --legs 8 --list list.json` over the 5 stored report
  dirs. The output is byte-identical to the committed `e2e/shard-weights.tsv` (`cmp` clean, stderr empty).
- **Stale sites.** `git grep` for 8-leg phrasings outside the archive and this change finds no stale e2e count. The
  remaining hits are the backend/jest jobs and the guard.
- **After set, job walls: all 60 independently confirmed.** I fetched `/runs/{id}/attempts/{n}/jobs` for 48898806881
  attempts 1 and 2, 48907373046 attempt 1, and 48913757169 attempts 1 and 2. All 60 e2e legs are `success`. Each
  `completed_at - started_at` equals the executor's `after-cpu.tsv` (60 joined, 0 mismatches). The per-attempt
  slowest and mean match the table exactly: 1271/920, 1203/897, 1129/870, 1245/917, 1091/918. The per-leg medians and
  maxes in "D5a after" match exactly. Each run's `head_sha` matches the measured heads it is claimed for.
  `git diff db8144b64 6167900f7 -- . ':!openspec'` is empty. Between 6167900f7 and 3ab2a820e, only the jest scripts differ.
- **After set, CPU models.** I downloaded the 36 `e2e-runner-shard-*` identity artifacts that still exist. These are
  the latest attempt of each run. All 36 `cpu_model` values match `after-cpu.tsv`. For the 24 attempt-1 legs of the two
  rerun runs, GitHub replaced the artifacts at the rerun, and the job logs do not print the CPU. Those CPUs rest on the
  executor's copies cached by immutable artifact id (`scratch/HEL-2087/runner/<artifactId>/identity.txt`, fetched by
  `after.sh`, which matches each artifact to its job window by creation time). They also agree with the interim record
  that was written into the escalation event before the reruns. I did not depend on mtime ordering.
- **Per-class after table** (recomputed from the verified rows): 7763 12 legs (20%), mean 1113, max 1271, 3 over
  1200 s (all leg 1: 1271, 1203, 1245); the other nine 7763 legs 1009-1129. 6975P-C 27/813/870. 9V74 8/933/1046.
  8573C 5/946/986. 6973P-C 4/909/1030. 9V45 4/775/810. 8370C not observed. All of these match the documents.
- **AC trace.** AC1 (measure across classes): the before set (264 legs) and the after set (60 legs) are both reported
  per CPU class. AC2 (more legs, before/after timings): 12 legs plus the tables. AC3 (slowest class at or under the
  line): NOT met on the EPYC 7763. measurements.md, the spec delta's delivery note and the PR #1429 body each say so
  plainly and include the per-class table, as the `accept` ruling requires. Per the ruling, the AC is treated as
  satisfied by that disclosure.
- **Profile claims.** The `hel1578` waits are at `e2e/hel1578-home-changed-dot.spec.ts:229/232`, with the rate-window
  comments as cited. The "no intent-preserving cut" reasoning holds.
- **Before set.** I recomputed it from `scratch/HEL-2087/legs.tsv` (the planning measurement's raw rows). This is where
  the defect below is.

### Verdict: REFUTE

### Change Requests

1. **The BEFORE per-class table misstates the Xeon 6975P-C row.** `measurements.md:12` reads "123 (47%) | 123 | 0 | 0
   | ... | 2 of 123". Raw `legs.tsv` has 121 success and **2 failures** for the 6975P-C: run 48741413898 attempt 1 leg 6
   (1017 s, `failure`) and run 48723777012 attempt 1 leg 6 (1017 s, `failure`). Change the row to success 121,
   failure 2, cancelled 0, and "2 of 121". I recounted the other rows' success/failure/cancel columns and they are
   correct (7763: 35/1/10; 8370C: 4/0/1).
2. **The "before mean / max (s)" figures are converted from minutes, not measured in seconds.** They are the planning
   table's one-decimal minute values times 60 (16.9 x 60 = 1014, 24.9 x 60 = 1494). They differ from the raw rows by up
   to 3 s. Recomputed from `legs.tsv` (success legs): 7763 1364 / 1495; 6975P-C 1012 / 1218; 9V74 1186 / 1443; 8573C
   1239 / 1354; 6973P-C 1102 / 1170; 9V45 991 / 1151; 8370C 1363 / 1477. These figures appear in:
   - both per-class tables in `measurements.md` (lines ~110-118 and ~194-202);
   - the "7763 mean fell from 1362 s" sentence in `measurements.md` and in the spec delta's delivery note
     (`specs/e2e-ci-sharding/spec.md`);
   - the PR #1429 body table.

   Fix it either way: recompute in seconds from `legs.tsv`, or label the column as "minutes x 60 (rounded)". The figures
   must be true as stated.

Both requests are edits to the evidence record only. The leg count, the code, the weights and the after-set figures
are verified correct, and no CI rerun is needed.

### Non-blocking notes

- CI on the final head `b016bdca8` (the merge of origin/main f9aafc47f, a backend-only HEL-2081 change) was `queued`
  when I checked (run 48922119383). Run 48920374383 for 706897117 was `cancelled`, superseded by the new head.
  `ci-complete` on the final head still has to go green before merge.
- `profile.md` 4.1 has small per-class sample counts (7763 n=4). That is fine for a profile and is labelled.
