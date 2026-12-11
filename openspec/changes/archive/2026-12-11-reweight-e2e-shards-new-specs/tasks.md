## Standing Constraints

(none promoted yet)

## 1. Docs

### Docs
- [x] 1.1 Verify HEL-2048 `outputKind` semantics in e7acd522a (schema, resolver, undecodable kind omitted?).
- [x] 1.2 Add one `outputKind` sentence to the CLAUDE.md `GET /api/dashboards/:id/panels` entry; no other CLAUDE.md edit.

## 2. Weights

### Data
- [x] 2.1 `cd frontend && nice -n 19 npm ci`; capture the before `plan` (DEV_PORT=7506) into the change dir as plan-before.txt.
- [x] 2.2 Poll run 48741413898 (bounded); pick five green main runs per design D1; record ids and any replacements.
- [x] 2.3 Download artifacts into .concertino/scratch/HEL-2074/art/<runId>; record kept attempt for duplicate artifacts.
- [x] 2.4 Generate list.json (`--project=dev`, worktree tree) into .concertino/scratch/HEL-2074/ (main checkout).
- [x] 2.5 Regenerate `e2e/shard-weights.tsv` with `weights --list`; save stderr (moves/drops) as weights-stderr.txt.
- [x] 2.6 Capture the after `plan` as plan-after.txt; evidence.md: leg totals and defaulted counts before/after.
- [x] 2.7 evidence.md: sample count and weight for each of the 13 specs merged since e1b5d362b (D2/D3 branch stated).
- [x] 2.8 evidence.md: R, overhead, predicted max/mean leg minutes (D5); escalate only if predicted max > 22.5.

## 3. Tests

### Tests
- [x] 3.1 Run the e2e-shard selftest (`node scripts/e2e-shard.selftest.mjs` or its npm script) green.
- [x] 3.2 Write profile.md per design D7 (run ids listed; per-leg median/max job + Run e2e step; imbalance; gaps).
- [x] 3.2a profile.md: for D8, slowest leg's CPU model (runner-record artifact) and leg factor per before run.
- [ ] 3.3 Commit; after the PR opens, report every e2e leg's job and Run e2e step time against the D5 prediction.
