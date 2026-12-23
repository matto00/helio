## Evaluation Report — Cycle 2 (evaluation-2.md)

Reviewed HEAD e76e19472c8939ca60530f1b7a2ee3c931dc0ede. The live-resolved base is 3d483a317c88075cdbaf85956f30953c76f4b27e
(origin/main), the same base as in cycle 1. The new commit e76e19472 touches only tests and openspec files:
`git diff 3521bc5e6..HEAD -- backend/src/main backend/project backend/build.sbt` is empty. So the production code is the exact code that
evaluation-1 ran through all 1349 suites, where the only red test was the one this cycle fixes.

My own fresh runs this cycle. The logs are in the main checkout under `.concertino/scratch/HEL-2234/eval1/`:

- I ran `testOnly ValueKeyedDifferentialSpec WideRowByteIdentitySpec WideRowRunSameHashSpec` with `nice -n 19 sbt -J-Xmx3g`,
  `HELIO_TEST_JVM_XMX=2g` and the lane DB (`cycle2-specs.log`). Result: 3 suites, 21 tests, 0 failed. Both project-path lines name this
  worktree. R1 is 0.56 against an allowance of 0.8; its control is 0.28. R2 is 0.11 against 0.5.
- I checked the executor's six shard logs, `full0.txt`..`full5.txt`. Each log names this worktree. Together they show 1349 suites
  (215 + 226 + 227 x 4) and 14,686 passed tests with 0 failed. In `full4.txt` the renamed pivot case passes. That is one test more than my
  cycle-1 total, which is the previously red test now passing. The logs are consistent with the claim, and my own runs above cover the files
  that changed.
- Hook steps (TMPDIR set to the hook scratch directory): scala-quality, spec-structure, openspec plus its selftest, repo-integrity,
  format:check and test-temp-dir-hygiene all exit 0. `npm run lint` errors are still only in the gitignored rendered `scripts/concertino/` files.
  The commit message discloses the `-n` (CON-185).
- `openspec validate keep-same-hash-wide-rows-linear` reports the change as valid, and `npm run check:openspec` reports it clean.

### Phase 1: Spec Review — PASS

Issues: none blocking.

- CR1(a), the MODIFIED delta. I extracted the live requirement "Value-keyed steps give the same output as before" from
  `openspec/specs/pipeline-value-keyed-steps/spec.md` and diffed it against the delta. The delta copies the requirement in full: the text,
  all four existing exception bullets and all three existing scenarios. It changes only three things. The lead-in sentence now also mentions
  "the one pivot row shape below". There is one added bullet for crowded pivot rows: the same keys and values, an insertion-ordered map,
  and pivots with 8 or fewer names per hash code unchanged. There is one added scenario, "A crowded pivot row". `proposal.md`'s Modified
  Capabilities now names the capability.
- CR2, the S6 order mutation. `mut-order-insight.txt` is the runner's whole output, with the sbt banner and the project path. With the
  mutation in place, "keep its fields in the order the previous insight pack printed them" goes red at `WideRowByteIdentitySpec.scala:62`
  with a reversed 5-column field list. `mutations.md` has the new row.
- The ticket's ACs and the owner ruling still hold, as recorded in evaluation-1. Constraints C1 and C2 are still honoured.

### Phase 2: Code Review — PASS

Issues: none blocking.

- CR1(b), the narrowed `ValueKeyedDifferentialSpec` pivot case (lines 88-106):
  - A trial where no old row is crowded still goes through `sameOutput`, which does exact `showRows` text equality: map class, field order
    and values.
  - In a trial that has a crowded row, the whole row sequence is compared with `newRows shouldBe oldRows` (row count and Map equality). Each
    non-crowded row in that trial is still compared by exact `showRows` text. Only the crowded rows are relaxed. For those, the test asserts
    Map equality, that the row is a `LinkedNameMap`, and that the index fields come first.
  - So the exact-text check is kept on every non-crowded row.
- The crowded-row guard is `crowdedRows should be > 0`. It counts rows that are crowded in the *old* implementation's output, so it does not
  depend on the code under test. It goes red whenever the generator stops producing a crowded pivot row, for example if the crowded
  `ValueDiffGen` profile were removed or `Trials` cut below the first crowded trial (profile 0 trial 556 is one). So it can fail and is
  labelled as a guard. No mutation run demonstrates it red; see the suggestions below.
- The test file is 197 lines. No other file changed size in this cycle.
- The R1/R2 wording is fixed in the `WideRowRunSameHashSpec` scaladoc, design.md Planner Notes and measurements.md, and the control comment
  now says 0.26.

### Phase 3: UI Review — N/A

There is no UI-affecting change: cycle 2 touches only tests and openspec change files.

### Overall: PASS

### Non-blocking Suggestions

- The crowded branch checks only the index-field prefix (`take(cfg.index.distinct.size)`). The delta also promises "then the value columns in
  group order". Asserting the full key sequence, for example against the old row's value columns in first-appearance group order, would pin
  that promise as well.
- The test decides whether a row is crowded from the old row's keys, which include the index fields. Production decides from the value-column
  names only. The two could disagree if an index field shares a hash with 8 value columns. No generated trial hits that today, because the
  case passes on every trial. Using the same set as production, the value-column names, would remove the edge.
- If a later gate wants the guard's red path on record, one throwaway run with `Trials` lowered below 556 would show it, provided profile 0
  has no earlier crowded trial.
- `openspec validate --strict` warns that tasks.md numbers its groups with `###` headings under one `##`. 3.6 also comes after 3.7. These are
  cosmetic; non-strict validation and `check:openspec` both pass.
- Carried from evaluation-1: the PR should name the out-of-scope `DataSourceWriteBackOps:141` `.toMap`.
