## Standing Constraints

## 1. Red evidence (before any implementation code)

### Tests
- [x] 1.1 Create the lane DB `helio_hel1588`; reproduce the ticket's REST repro on current main against it (repro is the route spec on the embedded test Postgres; lane DB created, unused by the specs)
- [x] 1.2 Write the route-level caption spec (D3: PATCH set/replace, leave-unchanged, null clear, blank clear, read back)
- [x] 1.3 Write the batch config-patch caption cases (D3: set and null clear through updateBatch, read back)
- [x] 1.4 Write the typed-config column guard spec (D2)
- [x] 1.5 Run the full spec files red; save verbatim runner output as `.txt` in the change dir and commit it (red-run.txt)

## 2. Fix

### Backend
- [x] 2.1 Add `image_caption` to `configColumnsOf` / `configColumnValuesOf` and update the tuple's doc comment (D1)

## 3. Verification and sweep

### Tests
- [x] 3.1 Re-run the specs from 1.2-1.4 green (green-run.txt); guard mutation (remove group_config) red, recorded in ac3-sweep.md
- [x] 3.2 Ran the panels route/persistence/domain-panel specs plus ApiRoutesAppearancePatchSpec (426 tests green); full backend shards are left to the evaluator gate
- [x] 3.3 helio-mcp forwards `caption` (null and blank) unchanged (D4); recorded in ac3-sweep.md
- [x] 3.4 AC3 sweep (D5): ac3-sweep.md
- [x] 3.5 `.claude/skills/helio-api-contract/SKILL.md` PATCH entry said only "updates appearance": updated (D6)
- [x] 3.6 Write `files-modified.md`
