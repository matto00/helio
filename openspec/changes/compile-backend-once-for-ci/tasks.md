## Standing Constraints

- [C1] Leg headroom metric (design D6): old layout = zero-compile boot (max 31 s) + ScalaTest "Run completed" time;
  new layout = measured "Compile and test" step. Pass = <= 720 s (>= 120 s under 840 s) on D4's projected heaviest
  leg, on every leg of the three proof runs, and zero historical-tail legs over 720 s after repacking with the new
  weights (D6(iii) method); any failure: stop and escalate with numbers.

## 1. Measurement (Done-when 1)

### Backend
- [x] 1.1 Probe locally which change kinds recompile every test source (D5) and record counts in evidence/measurement.md
- [x] 1.2 Pull fresh JUnit for three recent green main runs; per-leg sums vs ScalaTest wall; before-profile (phases,
  20 slowest suites, per-shard test counts reconciled); add HEL-527's PR runs to the leg table
- [x] 1.3 Regenerate test-suite-weights.tsv with the documented command; record predicted per-leg totals before/after
- [x] 1.4 Check D6(i) and D6(iii) (pass/fail, method in D6): heaviest leg <= 720 s, 0 tail legs > 720 s; escalate if not

## 2. Compile once (D1-D3)

### Backend
- [ ] 2.1 Add scripts/ci-backend-compiled.sh pack|unpack (symlinks kept, zstd, < 400 lines); verify a local round trip
- [ ] 2.2 Add the backend-compile job (restores, prune canary, .jvmopts + ci-sbt Test/compile, pack, upload under a
  job-output name, main-only prune+saves, diagnostics upload); verify YAML parses and check:ci-complete-needs passes
- [ ] 2.3 Make legs need backend-compile, download needs.backend-compile.outputs name + unpack, drop prune/saves, keep
  "Compile and test"; verify check:ci-sbt-guard, check-ci-backend-selftest-leg and their selftests pass
- [ ] 2.4 Add the leg's stale-hand-off warning (D3) and verify it on a saved log containing a compile line

## 3. Bounds (D6)

### Backend
- [ ] 3.1 Set compile job deadline/step/job bounds from a CI cold compile (scratch cache-key prefix, nothing restored,
  the D7a run) with >= 25% headroom; record the arithmetic

## 4. Tests and proofs

### Tests
- [ ] 4.1 Red first: commit a raw red run of each new/changed guard or selftest (e.g. ci-complete-needs mutation)
- [ ] 4.2 Run npm run selftest:ci-sbt and the ci guards' selftests locally; save raw output as evidence
- [ ] 4.3 CI hang proof (D7b) on a scratch commit: deadline stop, thread dump, artifact, no legs, ci-complete red; revert
- [ ] 4.4 CI full-recompile proof (D7a): three green runs + one single-leg rerun, each leg's step vs 840 s, compile
  job heap 3221225472, after-profile; revert
- [ ] 4.5 Update docs naming the backend job layout (MISTAKES.md, extract-fresh-junit.py usage); openspec validate passes
