## Evaluation Report — Cycle 2 (evaluation-2.md)

Reviewed head: `238d9eddc9a91cbe90276535f5ae8f140fb7eb25`. The diff base was resolved live as `4b39fefb3` (origin/main,
unchanged since cycle 1). The delta since cycle 1's head `0f6504cb3` is one commit, 238d9eddc. It touches 4 files:
`e2e/README.md`, `measurements.md`, `specs/e2e-ci-sharding/spec.md`, and the committed `evaluation-1.md`. The
committed `evaluation-1.md` is byte-identical to the durable copy. No code changed, so cycle 1's code, security,
e2e and weights verification still applies unchanged (see evaluation-1.md).

### Phase 1: Spec Review — PASS
- **CR1 (resolved).** `e2e/README.md:159` now says the balance line is on the plan: per-leg weighted spread from
  `node scripts/e2e-shard.mjs plan <legs>` is at most 15 s. The measured imbalance is reported with a per-CPU-class
  table and is not bounded (HEL-2093 owner ruling 2026-12-12). This matches the MODIFIED delta and constraint C4. The
  historical HEL-1361 parenthetical keeps the earlier bar only as history, which is accurate.
- **CR2 (resolved).** `measurements.md` ("Task 3.1 / 4 / 5") now discloses the C1 deviation. Only the backend red was
  committed first (41c784cea). `red-e2e.txt`, the deploy-scan selftest and the helper landed together in 52d518ed5,
  and the jest spec came in b0ad261ee, after its helper. It names the mutation runs as the failing evidence and says
  history is not rewritten. All of this matches `git log`.
- **New delivery note in the delta (headroom requirement).** Its numbers match what I verified from the GitHub API in
  cycle 1:
  - 70 legs, 1 of 16 EPYC 7763 legs at 1210 s (attempt 4, leg 1).
  - The other 7763 legs took 953-1139 s; other classes at most 1022 s.
  - 7763 mean 1047 s, against 1132 s before (4 of 33 legs over 1200 s).
  The note says the requirement is NOT met and leaves the decision to the owner.
- **PR body updated.** It has a "Result: the 7763 acceptance criterion is NOT met" section with the same numbers and
  the leg-1 investigation outcome. The counting-attempts box is ticked with that caveat, and the PR is still a draft
  pending the owner.
- The 7763 acceptance criterion is NOT met (1 of 16 legs at 1210 s). Per the brief this is the owner's decision, not
  an executor defect.

### Phase 2: Code Review — PASS
- Fresh gates on 238d9eddc: `npm run format:check` exit 0, `npm run lint` exit 0, `npm run check:openspec` clean.
  Only markdown changed. The backend, jest, e2e and selftest gates from cycle 1 cover unchanged code.

### Phase 3: UI Review — N/A
None of the triggers match, as in cycle 1.

### CI
- Run 49087769642 (head 0f6504cb3, cycle 1's head): completed success, including `ci-complete`. Every job succeeded.
  The 14 e2e legs took 701-1032 s; the slowest was leg 9 at 1032 s on a Xeon 8573C. There was no EPYC 7763 leg in
  this run (CPU from each leg's runner record). This is a 6th all-green attempt and was not rerun.
- Run 49090000840 (head 238d9eddc): still in progress at review time. security had succeeded; backend, frontend,
  frontend-jest, docker-image, e2e-prod-build and e2e legs were in progress or queued. The commit changes only
  markdown. Nothing was rerun.

### Overall: PASS

### Change Requests
none

### Non-blocking Suggestions
- Confirm that run 49090000840 finishes green before un-drafting or merging.
- The 7763 headroom outcome needs the owner's ruling, as stated in the PR body and the delta note.
