## Evaluation Report — EVAL_CYCLES=0 (evaluation-1.md)

Reviewed: `f782469e1133f457aee8024f4606b4f795120fdf` (two commits) against base `19936da84d28a37415ca90b67a0a80dc6b58e832`.

### Phase 1: Spec Review — PASS
Issues: none.

- AC1: I ran `gen-test-suite-weights.py` on the kept JUnit reports: byte-identical to the committed table. I also
  extracted those reports again from the 40 artifact zips (identical) and compared one run's step windows with the GitHub
  API (equal). The 1489 rows match the 1489 suites the newest main run produced. `judge.py` gives the figures in
  `design.md` and `backend-split.txt`: groups 1018 to 1026 s, heaviest 1.005 over the mean, replayed maximum 784 s.
- AC2: the e2e table regenerates byte-identical from the 54 runs with `--legs 14` (see the first suggestion). A fresh
  `playwright test --list` gives the same 344 specs and 2047 tests as the `list.json` that was used. `plan` prints no
  `defaulted` and no `stale` line.
- AC3: the second commit changes only the `ci.yml` strategy block and its comment, the spec delta, `plan-17.txt` and
  two task boxes.
- AC4: `defaultE2eLegs()` reads the matrix, and the selftest fails when `max-parallel` differs. A search for other
  repeated leg counts found only dated history.
- AC5: all 15 rows of the run table in `profile.md` (slowest leg, mean leg, legs over 1200 s, failed legs) match
  attempt-1 data that I fetched from the GitHub API.
- C1 to C7 are honored. The branch does not exist on the remote. C7 applies right before the push.
- 700 s is not reached in five groups once the open pull requests land. The design reports this and leaves the layout
  choice to the owner, so it is a stated limit and not a silent change to the target.
- The delivery notes in both spec deltas say that the CI measurement is still to come.

### Phase 2: Code Review — PASS
Issues: none blocking.

Fresh runs on the final commit, all exit 0: e2e shard selftest (31 cases), `check:ci-sbt-guard` and its selftest,
`check:openspec`, `check:spec-structure`, `openspec validate --strict`, `lint`, `format:check`.

First commit alone (`0843c8f0f`, separate detached worktree, now removed): 14 legs and `max-parallel: 14`; the same
checks except `lint` and `format:check` were run there and exit 0. The second commit changes no linted code.

Backend planner, through sbt `eval` on this tree: default for weights 1 to 8 is 6.0, empty table 1.0, a dropped and a
duplicated suite are both refused by name, and the new table packs into 1023/1023/1023/1022/1023 weight-seconds.
`testFull` was not run, on instruction: no product or test code changed.

The 17-leg plan reproduces exactly: legs of 1411 to 1413 s, spread 2 s (limit 15 s). At 14 legs: 1713 to 1716 s.

Not done: a mutation of `ci.yml` by hand in the scratch worktree. The agent guard refused `sed -i`, and my replacement
patch did not apply. The committed selftest has this mutation (a longer list with the old `max-parallel`, and a missing
or empty list); it passed at both commits.

### Phase 3: UI Review — N/A
No file matches the UI triggers.

### Overall: PASS

### Non-blocking Suggestions
- `evidence/e2e-regeneration.md`, the command block: the command does not work on the final commit. The default is now
  17, so it exits 1 with "expected exactly 17 shard reports, found 14". Add `--legs 14`. This matters because C7 asks for
  exactly this regeneration right before the push. With `--legs 14` the output is byte-identical.
- `--legs` is one value for all run directories, so after this change 14-leg and 17-leg runs cannot be read in one
  regeneration, and D2's long window starts again from zero. State this in the README, or let `weights` accept each run
  directory's own count in a later ticket.
- The ticket says hel2274 takes about 100 s in CI. Its test durations in the three clean runs that hold it are 79, 67 and
  71 s, so the row of 71 is right. Mention the difference in the pull request.
