## Evaluation Report — EVAL_CYCLES=0 (evaluation-2.md)

Reviewed: `90aed1cff9d35b5acc8da6478cbb2cb3c427aa3e`, whole branch against `main` at `8c5e5b1c267dcdfaa2b130608f77cb998232343e`.

### Phase 1: Spec Review — PASS
Issues: none blocking.

- AC1: the backend table regenerates byte-identical from the 11 runs. The JUnit reports are also identical when extracted
  again from the 55 zips, and the step times of the three new runs match the GitHub API. `judge6.py` on the committed table
  gives only lines that are in `backend-split.txt`: six groups are 1.0% over the mean with a replayed maximum of 698 s on
  main, and 3.5% and 737 s with the open branches landed. Both are inside the headroom budget (5%, 840 s).
- AC2: the e2e table regenerates byte-identical from the 57 runs, with a Playwright list I made on the merged tree. All 347
  specs have a row; `plan` prints no `defaulted` and no `stale` line.
- AC3: 17 e2e legs and six backend legs in `ci.yml`, and both spec deltas say the same. The backend delta keeps every
  scenario of the requirement it replaces.
- AC4: see the mutations in Phase 2.
- AC5: the three new rows in `profile.md` match attempt-1 data from the GitHub API.
- No other place states five backend legs or 14 e2e legs as current. What a search still finds is dated history, plus the
  two canonical specs, which the deltas replace at archive time.
- The active constraints are honored. The branch is not on the remote. C2 is retired, with the reason in D5.
- D7 says that the queue simulation was not run again with six backend legs. The owner decided with that known.

### Phase 2: Code Review — PASS
Issues: none blocking.

Fresh runs on the reviewed commit, all exit 0: `check:e2e-shard:selftest` (31 cases), `check:ci-sbt-guard` and its
selftest, `check:openspec`, `check:spec-structure`, `openspec validate --strict`, `lint`, `format:check`.
`testFull` was not run, on instruction: no product or test code changed.

- sbt `eval` of `TestShards.select` over the merged tree: 1531 suites, none without a row, each on exactly one of six legs
  (890 to 891 weight-seconds).
- The 17-leg plan equals `plan-17.txt`: 1426 to 1429 s, spread 3 s (limit 15 s).

Mutations of `ci.yml`, applied with `git apply` in a throwaway worktree (removed):

| Mutation | Result |
| --- | --- |
| backend list to seven, nothing else | guard exits 1 and names both stale values |
| backend list, `max-parallel` and last-leg condition to seven | guard and its selftest pass with no other edit |
| e2e list to 18, nothing else | e2e selftest fails: "max-parallel is 17 but the e2e matrix lists 18 legs" |

### Phase 3: UI Review — N/A
No file matches the UI triggers.

### Overall: PASS

### Non-blocking Suggestions
- Run 52137452251 is in the e2e table although `e2e (13)` failed on its first attempt. The e2e-ci-sharding scenario "An
  incomplete run is excluded" keeps a run with a failed leg out of weight generation. I do not count this as a violation:
  every leg is green in the final state, the report used is the green one, and D2 discloses it. Without this run only
  `hel606-incremental-sync.spec.ts` loses its row (54 s) and the other rows move by at most 7 s. At the regeneration
  before the push, use a main run that is green on attempt 1 instead if there is one. If not, state the attempt rule in
  the spec delta.
- `--legs` is one value for all run directories, so 14-leg and 17-leg runs cannot be read in one regeneration. After the
  merge the long window of D2 starts again from zero. Say so in the README, or make a small ticket for it.
- The first design figures for "over 700 s" come from replays. The first main runs with six legs are the real check of
  698 s and 737 s.
