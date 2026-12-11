# HEL-2074: Regenerate e2e shard weights again once tonight's new specs have CI timings

## Description

HEL-2067 regenerated `e2e/shard-weights.tsv` on 2026-12-11. Spec files merged after that have no weight row, so they
count at the median: the hel2033 pane specs, the split hel2034 add-source specs, `hel2064-live-grid-locator` (about 4 s,
weighted 46 s), and HEL-2029 and HEL-2035 once they land. Leg 2 had the least headroom before (19.1 min of Playwright
against a 25-minute job).

## Acceptance criteria

- [ ] Once five main CI runs include these specs, regenerate the table with `node scripts/e2e-shard.mjs weights --list`,
  following the e2e README.
- [ ] `plan` shows no defaulted specs, and the next main run's slowest e2e job is well under 25 minutes.

## Driver brief additions (owner rulings 2026-12-11)

- Dispatch now (in parallel with HEL-2076) because main CI keeps hitting e2e job time limits: e2e (6) hit the 25-minute
  job timeout on 0c65851a6 (run 48733750326; rerun 23.3 min), legs ranged 16-25 min on that run.
- Not every new spec has five main runs yet (HEL-2035 merged 0c65851a6, HEL-2048 e7acd522a; HEL-2029 not merged). Use
  the most recent main runs that complete all 8 legs; a run whose `gh run download` fails (duplicate artifacts from a
  rerun) is replaced by another. For a spec with no main timings, design.md states what was done and why.
- Evidence: before/after `plan` leg totals and defaulted-spec counts; PR CI's slowest e2e leg clearly under 25 minutes,
  every leg's time reported.
- Folded in: add `outputKind` to the CLAUDE.md entry for `GET /api/dashboards/:id/panels` (HEL-2048, e7acd522a), semantics
  verified against that commit; the CLAUDE.md edit stays within that one entry.
- Do not edit the `.github/workflows/ci.yml` frontend job (HEL-2076). No UI change; no browser proof.
