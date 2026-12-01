## Standing Constraints

- Lane constraints: /home/matt/Development/helio/.concertino/scratch/HEL-1916/lane-constraints.md (binding). Committed mutation transcripts hold test output only, never a diff of mutated source.

## 1. Evidence the current test is blind

- [x] 1.1 With mutation mA (design D4) applied to `InsightRenderService` and main's spec unchanged, run the full
  `InsightRefreshGrantRecheckSpec` on the lane DB; record that the current failed-re-check test stays GREEN as
  `.concertino/runs/HEL-1916/evidence/mutations/mA-old-test-green.txt` (and committed as .txt in the change dir); revert mA

## 2. Test change

- [x] 2.1 Rewrite the failed-re-check test per design D1-D3 (one instance, fail-once repository, second refresh
  `started = true`, render reaches the model, repository called twice, rename); verify the full spec file is green on main
- [x] 2.2 Re-apply mA; run the full spec file; record the new test RED on `started = false` as
  `.concertino/runs/HEL-1916/evidence/mutations/mA-new-test-red.txt` (and committed as .txt); revert mA and verify
  `git diff -- backend/src/main` is empty

## 3. Verification

- [x] 3.1 Run every insight spec file under `backend/src/test/scala/com/helio/services/insights/` on the lane DB and
  confirm green; verify the Scala quality / pre-commit gates pass on commit
