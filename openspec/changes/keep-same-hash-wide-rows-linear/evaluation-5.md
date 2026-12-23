## Evaluation Report — doc-only round after evaluation-4 (evaluation-5.md)

Reviewed HEAD 5810bf8f57c0607e9dccfbe2093347da77ebdf91. The base is cb5ad311503ffcb6d87c70278e95d960a504fad0 (origin/main), resolved live.
The only new commit since 29eb747d1 is 5810bf8f5.

### Phase 1: Spec Review — PASS

Issues: none.

- **Scope.** `git diff 29eb747d1 HEAD` touches exactly two files: `measurements.md` (+3/-3) and `mutations.md` (+14/-1). No code, test or
  other openspec file changed.
- **Evaluation-4 CR1 (the swap) is fixed.** `measurements.md:97` now attributes the excess ratio 1.18 (850 - 190 = 660 ms) to
  `mut-excess-revert-pivot.txt` and 2.74 (1800 - 240 = 1560 ms) to `mut-excess-revert-schema.txt`. Lines 109-110 now name the pivot revert as
  the smallest regression at 1.18. Searching the change's docs for "schema revert", "pivot revert", 1.18 and 2.74 finds no remaining swapped
  mention.
- **Evaluation-4 CR2 is done.** `mutations.md` has a new "Cycle 4 and 5" section. It states that R1 uses
  `RequestCpu.excessBelowHashedMap`, and that the earlier whole-run R1 ratios belong to the previous R1 method. It adds five rows. I checked
  every figure against the `MEASURED ... ratio` line of its raw file:
  - `mut-warm-revert-schema.txt`: R1 3.59 (2080 ms against a 580 ms hashed map). Matches.
  - `mut-warm-revert-pivot.txt`: R1 1.78 (1030 against 580), and P1 1.00 (490 against 490). Matches.
  - `mut-warm-revert-insight.txt`: P6 1.45 (710 against 490). Matches.
  - `mut-excess-revert-pivot.txt`: excess 1.18 (850 - 190 = 660 ms, hashed map 560 ms). Matches.
  - `mut-excess-revert-schema.txt`: excess 2.74 (1800 - 240 = 1560 ms, hashed map 570 ms). Matches.
- The cycle-1 schema row now notes that its ratio (3.07) belongs to the earlier R1 method and is superseded. That is accurate.

### Phase 2: Code Review — PASS

Issues: none.

- No code changed, so evaluation-4's code findings and its fresh runs at 29eb747d1 still apply to this head. No new test run is needed, and
  nothing in this diff gives a reason for one.
- `npm run check:openspec` passes. Prettier `--check` passes on both edited files. The commit message says it was committed with `-n`, for
  the same rendered-script lint reason as before (CON-185).

### Phase 3: UI Review — N/A

This round changes only openspec docs.

### Overall: PASS

### Non-blocking Suggestions

- Carried from evaluation-4 and still optional: an R1 excess allowance of about 0.4, if the skeptic agrees; alternating the twin/request
  order inside each triple; and naming `DataSourceWriteBackOps:141` as out of scope in the PR.
- `evaluation-4.md` is untracked in the worktree. Its durable copy is already persisted, but the orchestrator may want it committed
  alongside the earlier reports.
