## 1. Red first (committed before any implementation)

- [x] 1.1 Measure on the base commit (design D7), in a detached worktree (`git worktree add --detach`, removed after):
  each step at 4,000 / 8,000 / 16,000 same-hash string values and the same counts of ordinary values, same-hash
  `Long` values for one step, `pivot`'s generated names (D6), and an ordinary throughput table per step. 3 runs per
  row, median and spread, in `measurements.md`; probe source committed as `.scala.txt`, raw output saved verbatim.
  Verify: the HEL-2212 figure (2.2 s for 16,000) is reproduced or corrected, with the numbers.
- [x] 1.2 Re-derive the site table of design.md Context by a fresh search (D8), with file and line, in
  `measurements.md`. Verify: every site is listed or a difference is reported; nothing outside the steps is changed.
- [x] 1.3 Raise the D6 `ESCALATION` (pivot names) with 1.1's numbers; record the answer in `measurements.md`.
- [x] 1.4 Red specs through the steps' public `apply`/`evaluate`: per site, same-hash values against ordinary values
  with `CpuTime.aboutAsFastAs` (sizes where today misses by at least 5x, whole red run under a minute), plus a
  bucket-sharing case (distinct hash codes, one bucket) for one step. Run on today's code; save the runner's output
  verbatim as `red-run.txt`; commit specs and output. Verify: each red test fails today.

## 2. Implementation

- [x] 2.1 `ValueGroups` and its `Canon` (D2-D4) with their comments. Verify: helper unit tests pass, each run below
  and past the threshold (9+ keys in one `##`): equality as `==`; first-seen key instance kept; `null` keys; NaN boxes
  (separate boxes distinct, one box found again by `get`); `BigDecimal("0.1")` with `0.1d`; `1.1f` against `1.1d`;
  `java.math.BigDecimal` `1` against `1.0` (distinct) and against `Int` 1 (distinct); `1`/`1L`/`1.0`/`BigDecimal(1)`
  merged in a crowded bucket with strings forced to the same `##`; `List(1)` with `Vector(1)` (merged) against
  `(1,)`-style tuples (distinct); `-0.0` with `0.0`.
- [x] 2.2 The nine steps per D5. Verify: every existing spec of those steps passes unchanged.
- [x] 2.3 D6 per the owner's answer only. Verify: as the answer requires.
- [x] 2.4 No file past ~400 lines because of this change. Verify: `wc -l` on every touched file.

## 3. Proof

- [x] 3.1 Differential tests: today's implementation of each step copied into the test tree as the oracle; outputs
  compared (`==` and serialized JSON, row order included) on thousands of generated inputs: small and large group
  counts, forced `##` ties, `null` keys, mixed `Int`/`Long`/`Double`/`BigDecimal`/`String`, composite keys, empty
  input, and every 2.1 case inside a bucket past the threshold (NaN rows past 8 as separate boxes and as a shared box,
  fractional `BigDecimal` against `Double`, `java.math.BigDecimal` scales, a crowded bucket mixing `1`/`1L`/`1.0`/
  `BigDecimal(1)` with strings forced to that `##`; whole doubles beyond 2^53 equal to a `Long`, e.g. `2^60d` and
  `2^60L`). The oracle excludes inputs holding a D3a `R` pair, and for join/lookup an `H` pair, by D3a's predicates
  (grouping keeps `H` pairs; pin: `aggregate` keeps `Long` 9007199254740993 and `Double` 2^53 as two groups); D3a's
  pin tests (crowded
  `R` pair splits in `aggregate`; `H` pair never matches in `join` and in `lookup`, one rounding and one exactly-equal
  `BigDecimal("4E19")`/`4.0E19`; crowded `R` pair does not match in `lookup`). Verify: green; a mutation that emits
  first-seen order fails it.
- [x] 3.2 Real fixture: run each changed step over a persona template CSV
  (`backend/src/main/resources/templates/`) with the old and new code; byte-identical JSON. Verify: green.
- [x] 3.3 After numbers: the same probe on the change, 3 runs per row, in `measurements.md` beside the base numbers.
  Verify: no same-hash row worse than about 3x its ordinary row; ordinary throughput within 10% of base (not met on the few-group join, lookup, window, pivot index and fillnull rows; met through the owner's D1 = accept).
- [x] 3.4 Mutations, each caught by a named test, in `mutations.md`: a Scala `groupBy` restored per site; threshold
  off by one; ordered index dropped; `Canon` treating `1L` and `1.0` as different; `Canon` merging distinct NaN
  boxes; a fractional `Double` canonicalised by its exact binary value instead of `BigDecimal.decimal`; a whole
  `Double` canonicalised by `BigDecimal.decimal` instead of its exact value; the second sentinel
  dropped; order reproduction replaced by first-seen; the last key instance kept instead of the first; `fillnull`
  keeping the last maximum; `dedupe keep last` off by one.
- [x] 3.5 Merge origin/main, re-run the affected specs, then `sbt testFull` in shards under the Bash timeout
  (`shards.md`). Verify: all green or each failure named against the flake list.

## Standing Constraints

Full text: `/home/matt/Development/helio/.concertino/scratch/driver/prompts/p2222.txt` (read it in full; it binds, and
its statements are claims to verify).

- [C1] Never read, grep, cat, source, copy or print any .env file, scripts/concertino/.concertino.env or
  .claude/settings.local.json; never dump an environment (env, printenv, set, export -p, /proc/*/environ). Servers only
  via start-servers.sh / stop-servers.sh. A permission refusal parks; never retry it in another shape.
- [C2] Quoted heredocs only (<<'EOF').
- [C3] No pkill/pgrep/killall; exact PIDs only. Stop every process you start (probes, sbt servers) before handing back.
- [C4] Parallel work at most 2 workers under `nice -n 19`; sbt runs start with exactly `nice -n 19 sbt -J-Xmx3g`;
  HELIO_TEST_JVM_XMX=2g; jest 3 workers, Playwright 2.
- [C5] Bash timeout 600000; sbt testFull in shards that finish under it; never background past it.
- [C6] Budget exhausted means escalate.
- [C7] The auditor merges only via scripts/concertino/merge-pr.sh with --match-head-commit, never --auto.
- [C8] No prod, release, concertino sync or MCP deploy.
- [C9] No claude.ai session link in commits or PRs.
- [C10] Use git -C for paths outside the worktree; no repo-tree copies in scratch (use git worktree add --detach).
- [C11] Known CI flakes (brief's list) get one named rerun; a second failure parks.
- [C12] Red run committed before implementation code; raw runner output saved by the runner (redirect or Write of
  verbatim stdout) as .txt, never retyped; mutations; full spec files.
- [C13] Scratch only in /home/matt/Development/helio/.concertino/scratch/HEL-2222/; TMPDIR for git hooks only:
  /tmp/claude-1000/s/763503473032/scratchpad/HEL-2222.
- [C14] Lane DB helio_hel2222 (jdbc:postgresql://localhost:5432/helio_hel2222?user=$USER), DATABASE_URL exported in
  the same command as anything that touches a DB.
- [C15] Do not edit files the parked HEL-2215 worktree changed (check with git -C <its worktree> diff --name-only
  origin/main...); report if needed. No migrations.
- [C16] Files edited with separate Write/Edit calls (tasks.md checkboxes included); no python, perl or sed in-place.
- [C17] Every measurement at least 3 runs, median and spread, before and after on the same machine state.
- [C18] Root eslint fails only on rendered scripts/concertino files (CON-313): run the other hook steps by hand and
  commit with `git commit -n`, saying so in the commit body.
