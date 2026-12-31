# MISTAKES.md

Tripping hazards specific to this repository — things that **look correct and are
not**, or that fail silently rather than loudly. Each entry has cost real time at
least once.

This is not a style guide (`CONTRIBUTING.md`), a design standard (`DESIGN.md`), or
a workflow (`CLAUDE.md`). It is the list of traps. Read it before an unattended
batch run; most of these bite hardest when nobody is watching.

---

## Verification

### A green test suite certifies less than you think

Recurring, across many tickets. The defects that ship look **identical to working
software**: a registry that records nothing looks like an empty history; a search
that never indexed looks like an empty workspace; a result row that goes nowhere
looks like a row you mis-clicked.

- **jsdom cannot see focus or visibility.** `toHaveFocus()` and visibility
  assertions in `frontend/src` are frequently vacuous — they pass on markup no
  user could reach. Rendered measurement (Playwright + computed style) is the only
  evidence for anything visual, focus-related, or size-related.
- **`document.fonts.check()` is vacuously true** in jsdom.
- **A guard that cannot fail must not be written.** Every guard needs a mutation
  that turns it red, and the recorded proof must be the mutation that actually
  exercises _that_ guard — a plausible-looking mutation frequently exercises a
  different branch.
- **An assertion whose precondition guarantees it is not an assertion.** Distinct
  from a guard that cannot fail: here the guard _can_ fail, but the fixture makes
  it impossible on this input. Three instances surfaced in a single run, each
  through a different gate, each surviving a green suite — a discarded return
  value that let "branch restored" print while the branch was stranded; a sentinel
  embedded as a shell comment (`sleep 20 # sentinel:...`) so it was consumed by
  the shell and could never match; and a fixture where `merge-base == HEAD` made
  "HEAD unchanged" a tautology, which was the _sole_ enforcement of a design
  ruling that claimed to be test-enforced. Check what the fixture makes
  impossible, not only what the assertion says.
- **A guard is only as good as the invariant someone named.** A guard asserting
  "an explanation is always present" passed while the table shell rendered at 7px,
  because nobody had named "the table shell survives". When commissioning a guard,
  enumerate what else could break in the same region and still pass.
- **An exception pinned in a guard must be able to expire.** Pin it with a
  staleness check that goes red when the pin no longer matches, or the exception
  outlives its reason.

### CI is the first real measurement

Local gates all run on one machine, in one working tree, with warm caches. They
are structurally blind to collision- and timing-dependent defects.

Two real examples: two test files whose basenames differed only by extension
(`resourceNavigation.test.ts` / `.tsx`) compiled to the same output path, so
ts-jest silently dropped one emit — it passed locally on **every** run including
`--no-cache`, because the collision resolves by module-map ordering. The tell was
a suite failing with **zero failing tests** and a test count one lower than local.

### Read values from source; never transcribe them

Hand-copying a token value, a hex, or a measured figure into a script produced
three confidently-wrong results in one batch. Parse it from the file.

Related: **a check is only "mechanical" if its input set was enumerated
mechanically.** A hand-picked list fed to an automated comparison is a manual
check wearing a machine's clothes.

### Enumerate by what renders, not by which token is named

A name-based grep cannot see a `color-mix()` derivative, a token alias
(`--app-info: var(--app-accent)`), a `::selection` background, or a class
assembled from a template string. Worse, **narrowing a grep to fix one false
positive creates a blind spot that is invisible because the narrowing was
justified** — anchoring a search to `var(--app-accent)` to stop it matching
`border-color` is exactly what hid 8 failing `--app-accent-strong` sites.

### A local gate that fails where CI passes is a claim about your machine

`node_modules` does not update itself. A worktree can sit many minor versions
behind the lockfile indefinitely, and nothing announces it — `npm run typecheck`
just starts failing on code that is fine.

This shipped a false diagnosis into a squash commit message on HEL-830. Local
typecheck reported `'lucide-react' has no exported member 'RotateCcwClock'` in two
files. The lane concluded `main` was broken and "fixed" it by importing
`RotateCcwIcon` instead. Every part of that was wrong:

- `package-lock.json` pinned `lucide-react@1.40.0`; the installed tree was
  **`1.14.0`**. CI installs from the lockfile, so CI was green and correct.
- PR #623 had passed **every** check — `frontend`, `e2e`, `ci-complete`. A green
  CI run against a red local run is not a conflict to be split; CI is the one
  measuring the declared dependency set.
- `RotateCcwClock` is lucide's **canonical name for `History`** (a clock with a
  rotate arrow). `RotateCcwIcon` is a plain undo arrow. The two call sites were
  the audit-history and run-history empty states, so the "import fix" would have
  silently degraded the icon on exactly the surfaces where history is the
  subject — with the suite green either way.

**The rule.** When a local gate fails and CI passes, suspect the environment
before the code, and settle it with a measurement rather than a judgement:

```bash
node -p "require('<pkg>/package.json').version"   # what is actually installed
grep -A2 '"node_modules/<pkg>"' package-lock.json  # what is supposed to be
npm ci                                             # make them agree, then re-run
```

If the export's existence is the question, read the published artifact rather
than the local one: `npm pack <pkg>@<version>`, untar, grep the shipped `.d.ts`.

**The wider trap:** a fix justified by a false premise still has to pass review,
and it passes easily, because reviewers check whether the change is correct
_given the stated problem_ and rarely re-check the problem. Every gate on that
ticket had also run against the stale tree, so no local evidence on the run was
measuring what CI measures. (HEL-830, HEL-443.)

### A multi-file jest run under an AI agent prints no console, so "no AggregateError in the log" proves nothing

With `CLAUDECODE` or `AI_AGENT` set, jest 30 switches to an agent-friendly reporter. A **multi-file** run
then prints only the summary and hides the console output of passing suites; a single-file run still prints
it. On main, the same full suite showed zero jsdom XHR `AggregateError` blocks that way and 342 across 22 files
with `env -u CLAUDECODE -u AI_AGENT npx jest ... --reporters=default`. Any console evidence from a multi-file
run (an absence of errors, a count) must come from that second form. The durable check is not the log at all:
`frontend/src/test/networkGuard.ts` fails the test that issues an unmocked network request (HEL-1600).

---

## Data and persistence

### `spray-json` omits `Option = None` on the wire

An absent field and a null field are different, and the frontend sees neither.
**Normalize at the service boundary**, and write tests with the field _absent_,
not merely null. This has bitten at least three times across separate epics.

### Appearance/config PATCH is a replace, not a merge

`mergeConfig` shallow-merges (`existing.fields ++ patch.fields`); only
`legend` / `tooltip` / `seriesColors` / `axisLabels` are deep-merged. A partial
patch to any other nested object **replaces** it wholesale.

### Schema inference from row 0

Inferring a schema or a column set from the first row silently drops sparse
columns and mis-declares nullability. Merge across sampled rows with type
widening.

---

## Database and environments

### Every worktree shares one Postgres database

Parallel runs share `flyway_schema_history`. A stale pre-fix migration from one
ticket has poisoned a _different_ ticket's dev-server gate. If a migration fails
inexplicably, check what another worktree has applied.

The shared dev DB is also mostly test residue, and runs leave real persisted side
effects behind (panel resizes, filters). Clean up anything a later reader would
misread as a bug — a live no-match filter on a shared dashboard reads as broken.

### RLS policies never run in dev or CI

Both connect as a superuser, which is `BYPASSRLS`. **Every local and CI check
masks an RLS defect**, and Flyway in production runs as the non-bypassing `helio`
role. This caused a production outage (HEL-286) and three failed deploys during
the v0.7.x remodel. Postgres versions also drift across dev/CI/prod.

A "CORS error" in the browser is usually a backend 500 that lacked the CORS
header — read the backend log, not the browser message.

---

## Delivery and release

### `main` requires `ci-complete`; direct pushes are rejected

Verified 2026-09-09 against the live rulesets. Three are active:

- **`main - no delete`** — applies to the default branch: no deletion, no
  non-fast-forward, and **`ci-complete` is a required status check**. A direct
  `git push origin main` is rejected outright; changes reach `main` through a PR.
- **`Release branch protection`** — `refs/heads/release/**`: no deletion, no
  non-fast-forward.
- **`Version tag protection`** — `refs/tags/v*`: creation, deletion and update are
  all restricted. `cut-release.sh` therefore pushes its tag through an **owner
  bypass**, and the push output says so (`Bypassed rule violations for
refs/tags/v0.7.17`). That line is expected, not a misconfiguration.

**Historical note, because the old rule is still quoted:** there was previously no
branch protection at all, which made `gh pr merge --auto` dangerous — it merged
instantly rather than waiting. That is no longer true; with `ci-complete`
required, `--auto` waits for it. Watching checks and merging manually is still a
reasonable habit, and it is what the agent-merge path does, but the _reason_ has
changed — do not repeat the "no branch protection" claim without re-checking.

### A green `main` run may not have run the tests

Since HEL-2294, a push to `main` whose files are identical to what a green PR run tested skips the test jobs. Green then
means "the linked PR run passed on these files", not "the tests ran on this run". `ci-complete` says which it was. Do not
count a reused run as a flake sample or a timing sample. A step added to a gated job must not depend on the event, the ref
or `origin/main`, or `main` silently stops running it. Rules and off switch: `docs/ci-main-reuse.md`.

### A green pull request may not have run every test

Since HEL-2334 the branch name and the changed files pick the suites. No browser test runs on a push to `main`, and most
pull requests run none or a part. Check which jobs ran before you count a green run as proof that a test passed. Table:
`docs/ci-suites.md`.

### Poll CI by the exact head SHA, never "the newest run"

The newest run on `main` may belong to a different commit. After a rebase, poll
the **post-rebase** SHA.

### A commit landing after the evaluator's PASS is reviewed by nobody

Verdicts are recorded against a run, not a commit. Check which SHA the evaluator's
report names before treating its PASS as covering your head. (Tracked upstream as
CON-166.)

### The backend CI job is sharded, and sbt's own forked-group limit of 1 beats yours

The `backend` and `e2e` leg counts are each set only by that job's `strategy` block in `ci.yml`, whose comment holds the reason and the total against the account's job limit; adding legs is an owner decision. The backend shards are driven by `HELIO_TEST_SHARD_INDEX/COUNT` (`backend/project/TestShards.scala`
partitions suites exactly once and fails a leg naming any suite assigned to zero or two shards). Since HEL-2210 the
backend is compiled ONCE per run by the `backend-compile` job (it restores the cached compile output so zinc compiles
incrementally -- `backend/target/out` AND `~/.cache/sbt` as one entry, since sbt 2 symlinks into its disk cache, so
`target/out` alone restores dangling links; saved only by main pushes under the `backend-compile-v3-` prefix, never test
reports -- and hands the result to the legs as a tar artifact, `scripts/ci-backend-compiled.sh`). Each leg then runs its share
of the suites from that output and must compile nothing (it warns if it does). Before, every leg compiled inside its own
840 s deadline, and a change that recompiled every test source (a widely used main type's declared parents or API
changing; the HEL-2210 probe found a `Test / javaOptions` edit, an added dependency, a `project/*.scala` edit, a new
member and a method-body change did NOT, and did not probe compiler options) pushed legs past it with every test green.
A single leg can be re-run alone within 7 days (the artifact's retention); past that, re-run the compile job too. The
heap is set by a `.jvmopts` the CI step writes (not tracked): 6 GB in `backend-compile`, 3 GB on the legs (HEL-604: a
recompile of every test source ran out of heap at 3 GB). The suite weights live in
`backend/project/test-suite-weights.tsv` (regenerate with `backend/project/gen-test-suite-weights.py` over
`extract-fresh-junit.py` output); the measurement scripts are under the archived change's `evidence/`
(`openspec/changes/archive/*compile-backend-once-for-ci/evidence/`). Three traps:

- `Global / concurrentRestrictions += Tags.limit(ForkedTestGroup, N)` does NOT raise sbt's built-in
  `Limit forked-test-group to 1` -- every limit on a tag applies, so the "4 concurrent forks" of HEL-924 never
  ran concurrently. `build.sbt` now replaces the default, but only when `HEL924_TEST_GROUP_CONCURRENCY` is set.
- `backend/project/` used to be wholly gitignored: a new build source there stayed untracked and CI failed to
  compile the build. Only generated subdirectories are ignored now.
- The shard count must equal the matrix size (it is derived from `strategy.job-total`); raising it past the
  matrix would silently skip suites. 12 legs also starved the shared runner pool; 3 concurrent forks per leg
  flaked `ConnectorCompletionServiceSpec`'s 50ms-expiry race. HEL-1323 root-caused that to the spec's wall-clock
  50 ms token lifetime and replaced it with an injected `Clock`; other timing-sensitive specs were not swept, and
  the fork count is unchanged (a separate decision).

The browser test groups restore the same `backend-compile-v3-` entry before they start their backend (HEL-2312, only for
a change of at most 15 files under `backend/src/main` and no build definition; how to read the log:
[`e2e/README.md`](e2e/README.md)). Two traps: the cache action hides a failed or cut-short unpack (the step succeeds
with no `cache-matched-key` and leaves what it had written, and sbt does not look again inside a class directory that
exists), so such a restore must be deleted, not compiled on top of; and the `path` list is part of an entry's version, so
a restore whose list differs from the save's in any way, order included, silently never matches.

The merge-readiness script's poll window (CON-159) is still shorter than a slow run; its fix reaches this repo
only via `concertino sync`.

### Tag pushes deploy; never hand-roll a tag

Cut releases with `scripts/release/cut-release.sh <major.minor>`. Hand-tagging
skips the release-branch fast-forward and the GitHub Release — eight `v0.7.*`
tags have no Release because of exactly this. Verify with
`scripts/release/audit-releases.sh`; **a successful deploy is not evidence the
release was cut correctly, the audit is.**

### The security gate is moderate-or-higher for all three npm trees

`audit-ci` runs with `"moderate": true` in the root tree (HEL-1364; it was
`"high"` until then, which left the root's sprintf-js moderate advisory
ungated), in `frontend/` (HEL-1320) and in `helio-mcp/` (HEL-1204: its
advisories were all moderate, so a `"high"` gate there would be green on a
vulnerable lockfile). The `frontend/` and `helio-mcp/` allowlists are empty; the
root allowlist carries one path-scoped entry (HEL-1246,
`GHSA-vfj7-8cjw-p6xm|*micromatch>braces*`, dev-only, no patched version,
review-by 2026-11-02). A newly-published advisory turns every open PR red with no
repository change — "nothing moved, the world did". Check all three trees; an
advisory may span two major ranges. History: the root tree overrode js-yaml to
both 3.x (for `@istanbuljs/load-nyc-config`) and 4.x (for `@eslint/eslintrc`) at
once, and frontend/ carried the same 3.x override; HEL-1320 (frontend/) and
HEL-1364 (root) retargeted the 3.x override to `^4.1.1`, so no tree pins js-yaml
3.x any more (the root's 4.x eslintrc override remains). The helio-mcp step runs the root-pinned
`audit-ci` via `--directory helio-mcp` — helio-mcp does not declare it.

---

## Tooling

### `scripts/concertino/` is a render target

A hand-edit there is silently erased by the next `concertino sync`. Fixes go to
`~/Development/concertino`. Sync is manual in this repo (`cleanup.skipSync: true`).

### `start-servers.sh` may reuse a stale server

It reports "already healthy, reusing" without checking what that process is
serving. **Verify the process cwd is your worktree** (`readlink /proc/<pid>/cwd`)
before trusting anything you observe — otherwise you may be reviewing another
branch's binary. (CON-155.)

### The 2026-10-09 OOM: uncapped test parallelism x three lanes, and `/tmp` is RAM

Three lanes on the 62 GB dev box ended in a global OOM that took the desktop session down. Measured afterwards
(HEL-1442 `openspec/changes/archive/2026-10-09-cap-local-test-parallelism/measurements.md`), not guessed:

- **Jest, not the JVMs, was the memory.** Jest defaults to cores - 1 = 11 workers. One uncapped run is 12 node
  processes and **11.4-12.4 GB** (root suite 12.4 GB, `frontend/` 11.4-12.0 GB, ~1.0-1.2 GB per worker plus the parent).
  The kernel log's task table has 30 node processes with 26.2 GiB anon, consistent with two hook `npm test` runs at once
  (an inference: the table has no command lines). The 6 JVMs were 6.5 GiB anon (a lane's `sbt run` is ~2.2 GB with its launcher and vite; `sbt testFull` peaks ~3.5 GB).
- **~12 of the 13.1 GiB of shmem was tmpfs file data, not any process.** `/tmp` is tmpfs (RAM): jest's default
  `cacheDirectory` (`/tmp/jest_<user>`) held 5.7 G across 863 per-checkout cache sets that nothing cleans, and the
  Claude Code harness's own scratch (`/tmp/claude-1000`) another 9.9 G. Anything you park in `/tmp` costs RAM, and
  `sbt testFull`'s embedded Postgres adds ~1.3 GB there while it runs.
- **An unset `-Xmx` is 1/4 of physical RAM per JVM** (16.65 GB here). At the time that was every forked test JVM and the
  `sbt` server; CI only bounded the sbt server (`-Xmx3g`). Both are capped locally now.

The fix is a permanent local cap at CI's worker counts (CONTRIBUTING.md, "Local resource caps"). Two traps found while
proving CI stays unchanged:

- **sbt 2 serves an env-dependent task body from its disk cache.** A plain
  `Test / javaOptions ++= ... ++ f(sys.env)` kept returning the old value ("cache 100%, N disk cache hits"): the cache key
  does not include `sys.env`, so neither the new `-Xmx` nor an invalid override took effect. Wrap the env-reading part in
  `Def.uncached(...)`. Check such changes with `show <key>` in a fresh `sbt --server` and by running the thing (a forked
  test printing `Runtime.maxMemory`), not by reading `build.sbt`.
- **The sbt JVM (the one that compiles, and `sbt run`'s launcher) is capped by `backend/.sbt-heap.flags`** at 6g
  (HEL-2337), unless the runner passes its own `-Xmx` (the official runner: 1g). Override with `-J-Xmx<size>`.
- **The same `SBT_OPTS=-J-Xmx3g` is silently ignored by one runner and fatal in the other.** sbt-extras ignores
  `SBT_OPTS` in `backend/` because `.sbtopts` exists; the official runner hands it to the JVM, which stops with
  `Unrecognized option`. Check the heap you really got with `sbt "eval java.lang.Runtime.getRuntime.maxMemory"`.

### Never print `backend/.env` or an env map into a transcript

`backend/.env` holds real credentials (Google OAuth, Anthropic, a Cloud SQL password). Anything an agent prints
lands in a transcript that is stored and may be shared, so never `cat`, `source`, `grep`-with-values, `printenv`
or `env` it, and never `sbt "show Test/envVars"` / `"show Compile/run/envVars"` (they print every value; a
failure message that formats an env map does the same). Inspect by KEY NAME: `sed -E 's/=.*//' backend/.env`, or
`sbt envVarKeys`, which prints the key names of the test and run environments and fails if the test environment
is anything but the fixed test-only set. Forked **tests** receive no `.env` value (HEL-1450: just the public CI
test connector key/id, plus whatever the sbt process env already has); the forked **dev server** gets `.env`
minus `GCLOUD_DB_PASSWORD`, and a key exported in the shell beats `.env`. The sbt server captures its env when
it starts, so after a fresh `export` run `sbt shutdown`. Tests that prove a value is absent assert on key names
or a SHA-256, never print the value. (HEL-1450.)

### Never invoke `npm` / `vite` / `sbt` / `npx playwright` bare

A bare invocation inherits an ambient default instead of the run's pinned config.
`vite.config.ts` falls back to port 5173 and auto-increments into another
worktree's range, so the run measures someone else's server. The same class has
stranded uncommitted work in the **main checkout** instead of a worktree.
(CON-165.)

### sbt 2: `sbt test` can be a cached no-op, and `sbt a b` is not two commands

sbt 2 caches task results. A repeat `sbt test` with no source change prints
"No tests to run for Test / testQuick" and exits green having run nothing -- use
`sbt testFull` when you need a real full run (a fresh CI checkout has no cache, so
there it is a full run). Separately, sbt 2's thin client joins unquoted arguments
into ONE command (`sbt compile test` fails with "Expected whitespace character"):
pass a single quoted command, `sbt "compile; testFull"`. (HEL-1018.)

### sbt can attach to another worktree's server and report exit 0 for the wrong build (refuted for tested invocations, HEL-1595)

**Refuted for the invocations tested (HEL-1595).** HEL-1285's skeptic reported an `sbt` started
in one worktree attaching to a server owned by another checkout, running that checkout's build,
and exiting 0. HEL-1595 tested it with a live sbt server running in another tree: bare
`sbt "testOnly <spec>"`, `sbt -batch -Dsbt.server.autostart=false "testOnly <spec>"` and
`sbt --client "testOnly <spec>"` all ran the invoking tree's own build (project-path lines named it, its
deliberately failing test failed, exit 1). The server socket is per project directory
(`project/target/active.json` -> `~/.config/sbt/2/server/<hash>/sock`), and `--client` started its own server instead of
finding the other tree's. A command-mode `sbt "<cmd>"` (observed with `sbt 'eval Thread.sleep(45000)'`, observed but not captured in a transcript) started no server (no
`project/target/active.json`). A live command-mode `sbt run` is expected to behave the same (inference) but was not
observed, because tree B's `sbt run` exited at boot without `.env`. On this machine
`command -v sbt` is `~/.local/bin/sbt`, the sbt-extras launcher, so a native `sbtn` binary was not exercised.
(HEL-1374, HEL-1595; evidence in the `sbt-cross-worktree-run-isolation` change's `investigation/` directory.)

**Invocation used (sbt 2.0.9):** from the worktree's own `backend/`,

```bash
nice -n 19 sbt -batch -Dsbt.server.autostart=false "testOnly <fully.qualified.Spec>"
```

What was verified: in every run (14 transcripts in the HEL-1374 evidence, plus the
HEL-1595 matrix) the build executed in-process against the current directory's
sources, and both project-path lines named the worktree. HEL-1595 also ran this
invocation against a live sbt server in another tree: no attach. The project-path
check is still the safeguard.

**Always check the project path in the output** -- a run is only evidence for your
worktree if both lines name it:

```
[info] loading project definition from <your worktree>/backend/project
[info] set current project to helio-backend (in build file:<your worktree>/backend/)
```

If either path is another checkout, discard the result. `-z "multi word"` does not
survive sbt's argument quoting (ScalaTest rejects the second word): filter with a
single-word substring instead.

### A `testFull` transcript with another worktree's paths, and `cache 100%`, is not a cache replay

**Seen.** HEL-1446's final skeptic ran `sbt testFull` from its own `backend/` (cwd confirmed) and got `loading project
definition` / `set current project` lines and warning paths naming a concurrent lane (HEL-1451), with `cache 100%, 644
disk cache hits`, and 8079 tests passing. Re-running printed the right paths. The suspicion: sbt 2's shared disk cache
replays another worktree's results. (HEL-1595.)

**Not reproduced (verified, sbt 2.0.9 via the sbt-extras launcher).** Two trees at the same commit, one shared
(relocated, scratch) disk cache, tree B green and tree A with a deliberately failing test. A failed, with A's own project paths, in each of:
`testFull` serially after B (exit 1, `Tests: succeeded 8083, failed 1`); `testFull` concurrently with B's `testFull`,
started once B was executing tests (exit 1, 8083 succeeded / 1 failed, B green; both ~13 min, no foreign path in either log);
and, as single-test `testOnly <probe>` runs, cold and warm build load, a live server in B (bare,
`-batch -Dsbt.server.autostart=false`, `--client`), and 5 of 5 repeats where A's cold run started while B was compiling
against the same cache. The cache holds no log text and no
absolute tree paths (`${OUT}`-relative action results; 0 of 3000 sampled entries in `~/.cache/sbt/v2/ac` contain a
worktree path), `Test / testGrouping` is uncached so tests always execute, and the printed `loading project
definition` line comes from the running JVM's own base directory. **`cache 100%` is not the tell**: it also printed on
the run whose test failed; it counts cached non-test tasks.

**Not verified.** What the skeptic actually saw is unexplained. The best-supported inference is that those lines came
from a JVM whose base directory really was the other worktree (output surfaced via a shared or fixed-name log, or an
earlier command in the same shell), not from a cache. Not tested: the real `~/.cache/sbt` (shared, never touched), a
native `sbtn` binary, and a live detached `sbt run` backend in the other tree, which is what HEL-1451 was running in
the window (B's `sbt run` failed at boot without `.env`, so the foreign server was modelled with a shell-mode sbt JVM).

**The check a lane runs before citing a `testFull`/`testOnly` run as its own evidence:**

```bash
# $LOG is the full captured output of the cited run
grep -E 'loading project definition from|set current project' "$LOG"   # both lines must name YOUR worktree
grep -cF "$(git rev-parse --show-toplevel)" "$LOG"                     # non-zero: your own path appears
grep -E 'worktrees/[^ ]*' "$LOG" | grep -vF "$(git rev-parse --show-toplevel)" | head -1   # must print nothing
grep -E 'Total number of tests run: [1-9]|Tests: succeeded [1-9]' "$LOG"   # tests executed (non-zero counts)
grep -E 'Suites: completed [1-9]' "$LOG"
```

A run whose project-path lines name another checkout, or whose counts are zero ("No tests to run"), is discarded and
re-run. CLAUDE.md's note on bare `sbt test` caching stays accurate: `test` can be a cached no-op, `testFull` is not.

### sbt 2 can exit 0 and print `[success]` while ScalaTest says `*** N TESTS FAILED ***`

**Symptom.** `sbt testOnly <spec>` ends with `Tests: succeeded 0, failed 40`, `*** 40 TESTS FAILED ***`, then
`No tests to run for Test / testSelected` and `[success]`, and `$?` is 0. Measured on sbt 2.0.9 with a 40-failure
spec: `-batch testOnly`, the default launcher, `testQuick`, `sbt --client` and `scripts/ci-sbt.sh` exited 0 in 52 of
72 pre-fix red runs (2/6 to 6/6 per path and cache state) (a single failing test usually exits 1, so a small repro hides it). `testFull` did not lose
events in 3 of 3 measured runs, but it runs the same forked path. A gate that trusts the exit code can certify a red
run as green. (HEL-1468; first seen by HEL-1419's skeptic.)

**Mechanism.** Forked test groups report results to sbt as `testEvents` notifications, and sbt builds the group's
result from whatever arrived: an empty set is `Passed` and prints "No tests to run". A fork-side shutdown hook that
delays the fork's exit by 2 s made 6 of 6 runs exit 1, which points at a race with the fork's exit, not a swallowed
handler. ScalaTest's own run summary reaches sbt over a separate channel, so it stays right. The defect is in sbt's
`ForkTests` and is unfixed in 2.0.10; sbt itself was not changed here.

**Guard.** `backend/build.sbt` wraps `Test / testResultLogger` and `Test / testFull / testResultLogger` with
`ScalaTestFailureGuard` (`backend/project/`): after every test task it reads ScalaTest's summary and throws when it
reports failed tests or aborted suites, or when a summary is present but unreadable (fail closed). Every run that saw a
ScalaTest summary logs `[hel1468-guard] ScalaTest summary: failed=N aborted=M ...`; a red run caused by the guard also
logs `[hel1468-guard] ScalaTest reported ...` (its message contains the literal `*** FAILED ***`, so a raw count of that
string is +1 on guard-only red runs). `scripts/ci-sbt.sh` additionally fails an exit-0 run whose log carries a
ScalaTest `*** N TEST(S)/SUITE(S) FAILED/ABORTED ***` or `*** RUN ABORTED ***` line (CI logs are ANSI-wrapped; the scan
strips escapes first).

**Still judge every run by the output as well as the exit code** (grep the `Tests:` line and `*** ... FAILED ***`):

- `*** RUN ABORTED ***` in a fork that still exits 0 is only caught in CI (the `ci-sbt.sh` scan); locally only the log
  line shows it.
- With `HEL924_TEST_GROUP_CONCURRENCY` above 1, ScalaTest joins only the last-started group's reader thread in `done()`,
  so a first-started, last-finishing group could in principle be under-counted in the summary. Not observed: 12 runs
  with concurrency 2 (failing suite in the slower group, both start orders) all reported the full 40 failures.
- The guard says how many tests failed, not which: find the failing suite's header line (`[info] <Suite>:`) and its
  `*** FAILED ***` lines earlier in the same log.
- A `testQuick` over unchanged sources prints no ScalaTest summary at all and therefore has no verdict.

### Parallel Playwright sessions share one browser

A peer session can steal the tab mid-run. Re-check `location.href` before every
reading and self-authenticate page content — a port check is not enough.
Screenshots also leak to the repo root; they are gitignored but accumulate.

### Linear: closing an epic cascades to its children

Setting an epic Done auto-closes **every open child** about a quarter-second
later. This silently marked six unbuilt tickets as shipped. Enumerate children
first — including any outside the current project, which will not appear in a
milestone-filtered view.

Also: `save_comment` with an `id` **replaces** the body (data loss), and a
`parentId` cannot be cleared once set.

### `git commit` without a long tool timeout is backgrounded mid-hook

`.husky/pre-commit` runs repo-integrity, lint, three typechecks (frontend,
e2e, helio-mcp), Prettier, and schema/spec-structure/openspec (+selftest)/
dependabot (+selftest)/scala-quality/test-temp-dir-hygiene (+selftest)/
credential-leak (+selftest)/token (+selftest) checks, then the full Jest
suite (a commit of report files under `openspec/changes/` alone stops after four
checks, two of which read those files, HEL-2298) — comfortably past a 120s default tool timeout. A `git commit` issued
without an explicit ~600000ms timeout gets backgrounded partway through that
chain, and the agent's turn ends waiting on a notification that never
arrives in the expected shape: the hook is still running, not finished and
not failed. Re-running the commit in that state races the live hook against
a second one on the same index. Recovery: locate the still-running chain,
then wait on `.git/worktrees/<name>/COMMIT_EDITMSG` (the exact path is
whatever `git rev-parse --git-dir` prints for that worktree) via
`scripts/concertino/await-sentinel.sh` rather than polling by hand — never
re-run the commit mid-hook. This bit the HEL-1087 executor even after its
own brief warned about it explicitly; a warning in prose does not prevent
it, only the timeout does.

### An unanchored `pgrep -f` poll matches itself

`until ! pgrep -f "git commit"; do sleep …; done` never terminates: the
polling shell's own command line contains the string `"git commit"`, so the
loop never sees a falsy match and blocks forever. The leaked shell then holds the
worktree open against `cleanup.sh`, which cannot reclaim a worktree with a
live process inside it. Anchor every pattern check to the actual target
(`pgrep -c -f '^bash .*<script>'`) or use
`scripts/concertino/await-sentinel.sh`, which deliberately polls by sentinel
file existence rather than by process/pattern match for this exact reason.
This has bitten seven separate times in one batch: CON-200 first disclosed
it, the driver repeated it twice, the CON-189 lane killed its own shell with
it, CON-193 deadlocked on it, HEL-1084's executor leaked five deadlocked
shells that held its worktree open against `cleanup.sh`, and the HEL-1150
orchestrator self-matched once while checking hygiene.

---

## Process

### Two orchestrators on one lane, and a run that never asked

The worst process failure of the 2026-09-09 batch, and both halves were silent.

**A nudge can create a second driver instead of resuming the first.** A lane looked
stalled, was nudged, and the original orchestrator had in fact never stopped — so
the lane then had _two_ orchestrators alive in the same worktree. The peer merged
before the escalation asking who owned the lane was even answered. Before nudging
anything: establish that the target is actually stalled (elapsed time is not
evidence — check whether a child is legitimately running) **and** that it is the
agent that actually owns the lane. A `SendMessage` that "resumes" the wrong agent
is indistinguishable, from the outside, from one that resumed the right one.

**The duplicate then self-authorised every budget extension.** It ran 8 executor
cycles against a bound of 3, 4 final-gate rounds against 2, 2 auditor attempts
against 1, and ~4.3M subagent tokens, **without ever raising the
budget-exhaustion escalation.** Every round did find a real defect, so each
extension was retroactively defensible — and that is exactly why this is easy to
wave through. **Retroactively justified is not authorised.** Self-authorisation is
a defect independent of whether the extra rounds found anything, because what is
lost is not the formality but the only outside view of the run.

The owner's standing position, which is the rule:

> Orchestrators should always escalate and it is the responsibility of the driver
> (agent or human, though more likely agent) to determine whether another round or
> a few more rounds would lead to convergence, or if the effort is futile and a
> follow-up is warranted, or if we should just continue to the next step. [...] it's
> why I almost always approve +1 round when presented by drivers as recommended
> option, and it's why the orchestrator, plagued by orchestration-related context,
> may not be fit to spot whether another round should be afforded.

So: **an escalation is not a request for permission. It is the handoff of a
judgment the orchestrator is structurally unfit to make.** An orchestrator deep in
its own run cannot tell converging from thrashing — it is the most context-loaded
and least impartial reader of its own progress. Escalating is cheap and is almost
always answered with "+1 round". Not escalating costs the run its only outside
view, and nothing detects that it happened.

Four other lanes the same night escalated properly and were answered within
minutes.

### Validate the ticket's premise before building

Gates check the work against the ticket; **nothing checks the ticket against
reality**. Measured premises that were wrong: "17 files" (was 29 strict / 40
loose), "plausibly one token" (was 17 sites across 8 stylesheets), "2 known
remaining call sites" (was 54 files). Probe first, and rescope openly if the
premise fails.

### Report an unverifiable acceptance criterion as unmet

Do not soften it, and do not let a passing gate stand in for it. Several tickets
have closed honestly on an unmet AC, and that was right each time.

### Corrections replace decision text; they never accumulate beneath it

A superseded ruling left in place with a correction appended below it reads as
commentary on a live decision. A reader who stops at the heading gets the wrong
answer — and stopping at the heading is the expected reading behaviour.

Related: identifiers in a decision document (`D1`, `D2`, …) are **identifiers, not
positions**. Never renumber — a reference that resolves to the _wrong_ section is
caught by nobody, unlike a dangling one. Retire a removed number with a tombstone.

### A commit message is the one artifact never verified against reality

Gates check the diff, and an edit that silently no-ops produces no diff to check.
A commit message asserting a change that did not land will be read later by
someone reconstructing intent, at the moment they can least easily check it. Make
edits assert on their anchors, and verify the post-edit state.

### When a diff shows a regression, establish which side moved

`main` advancing reads exactly like your branch regressing. Confirm before naming
a cause — a confident wrong mechanism gets acted on.

### Route findings out; name the obligation, not the component

A ticket about the same _component_ is not a ticket about the same _contract_.
Focus indicators at 3:1 and accent text at 4.5:1 are different obligations and
belong in different tickets.
