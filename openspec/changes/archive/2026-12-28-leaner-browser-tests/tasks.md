## Standing Constraints

- [C1] Every reduced check has a planted product fault that a remaining test turned red for, recorded in faults.md; if none can, the copy is restored.
- [C2] No sign-in, permission, row-level security, secrets, billing or data-loss check is removed; doubtful ones stay and are listed for the owner.
- [C3] No product code, no sign-in helper and no other lane's branch changes; planted faults are reverted and `git status` is clean after each.
- [C4] Tests of colour, contrast or painted pixels keep both themes; the reason for each one-theme file is in ledger.md.
- [C5] Kept tests keep their exact titles.
- [C6] Timings compare only at the same worker count (2) and similar load; the load is noted.

## 1. Baseline

- [x] 1.1 Install dependencies, start the lane's servers on the lane database with the CI test hooks on, check with one spec
- [x] 1.2 Save the list of tests (`playwright test --list`) and run the "before" batches for every file to be touched; save JSON reports

## 2. Faulty tests (before the cuts)

- [x] 2.1 Prove by a run that output-history is measured while loading; prove the swallowed 5 s wait in mode.ts
- [x] 2.2 Fix both; check the other dialog cases for the same fault; faults and red runs recorded

## 3. Stylesheet guard

- [x] 3.1 Write themeSizeParity.css.test.ts with its own bad-CSS cases; red on a real planted size rule, green on the tree

## 4. One theme

- [x] 4.1 Read every G1 file under R1 and R5 and record keep-both or one-theme with the reason
- [x] 4.2 Cut the files; run each; planted faults red
- [x] 4.3 Remove unused code

## 5. Fewer repeats

- [x] 5.1 Background contrast (G2)
- [x] 5.2 Dialog scroll (G3)
- [x] 5.3 Home load and Home placeholder (G4, G5)
- [x] 5.4 Phone sweeps and the weekly run (G6)

## 6. Screenshot-only tests

- [x] 6.1 Compare assertions with the keepers, move what is unique, remove (G7)

## 7. Waits and flaky tests

- [x] 7.1 Changed-dot tests and hel1582 pauses (G8)
- [x] 7.2 hel516:239 and hel2269:107 (G10), with red runs

## 8. Finish

- [x] 8.1 Regenerate the shard weights (G12), plan before and after
- [x] 8.2 Correct the home-page spec sentence, README and comments that describe old matrices
- [x] 8.3 "After" batches, timing.md table, ledger.md and faults.md complete
- [x] 8.4 Lint, format, e2e type check, e2e script checks, jest for changed files
