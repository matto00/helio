## Skeptic Report — final gate (round 2, skeptic-final-2.md)

I reviewed HEAD `a2a9b378e6837f92035189250018bfda77981e7c` against the live base `2d8b6844bcb2fdda0af50d27427071d083bc1ed4`,
which `resolve-review-base.sh` returned with exit 0. This is a scripts/CI-only change, so I started no servers and no DB, and I read no `.env` file.

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=task/migration-version-merge-guard/hel-1996`.
- **Diff scope:** 17 files changed. The code is `scripts/check-migration-versions.mjs` (140 lines), its selftest (270 lines),
  two `package.json` scripts and seven lines of `ci.yml`. There is no `.husky/**` diff (C4).
- **Required wiring:** the `frontend` job has no job-level `if:`, and its checkout is a plain `actions/checkout@v7`.
  The new steps at ci.yml:166-172 have no step `if:`. `frontend` is in `ci-complete.needs` (ci.yml:942), and
  `ci-complete` fails on any `failure` result. Workflow triggers are `push: main` and `pull_request: main`, with no path filters.
- **Round-1 CR (`ls-tree -z`) is fixed:** script lines 85-98 now pass `-z` and split on `\0`. The new selftest case at
  lines 231-240 covers it. `evidence/red-nonascii-ref.txt` shows that case red before the fix.
- **Gates re-run (TMPDIR per C13):**
  - `npm run check:migration-versions` printed OK, exit 0.
  - The selftest ran 21/21 PASS, exit 0.
  - `node scripts/check-migration-versions.mjs --ref 3a4d75ab3` exited 1. It named `V153__cap_api_token_expiry.sql`,
    `V153__oauth_states_binding_and_pkce.sql` and `V154` (AC3 and AC4 on the real V153 commit).
- **My own mutations** ran on a scratch copy at `$TMPDIR/mut`, with the real `db/` symlinked in. The tree was not
  edited, and `git status` shows only the untracked reports.
  - M1: `run()` ignores clashes (`const clashes = []`). Three CLI cases went red: the subdirectory dup, the `--ref`
    dup and the `--ref` non-ASCII dup. "3 check(s) failed", exit 1.
  - M2: the `-z` fix reverted (no `-z`, split on `\n`). `cli --ref: a same-version pair with a non-ASCII name` went
    red, "1 check(s) failed". The new case genuinely guards the round-1 fail-open.
- **AC2 gap statement:** design.md D4, the script header (lines 13-15) and ci.yml:166-170 all say the same three
  things, and they are accurate against the ruleset facts in ticket.md:
  - strict policy is off, so a sibling merged after a PR's run is not seen for human merges;
  - the `push: main` run detects such a duplicate after the fact;
  - lane merges will be covered once CON-287 ships, and until then the lane-brief `ls-tree` step remains.

  The statement is not misstated, and per the owner ruling the unclosed gap is not a REFUTE.

- **NEW fail-open: the name rule is narrower than what Flyway loads.** The regex at script line 23 is
  `/^V(\d+(?:[._]\d+)*)__.+\.sql$/`. It has a case-sensitive `.sql` suffix and requires a non-empty description after `__`.
  Flyway 10.20.1 (the project's version, default config: `Database.scala` sets no prefix, suffix or separator) is looser:
  - `Scanner.getResources` uses `StringUtils.startsAndEndsWith`, which compares
    `str.toUpperCase().endsWith(suffix.toUpperCase())` (StringUtils.java:310).
  - `ResourceNameParser.stripSuffix` does the same (line 111).
  - `splitAtFirstSeparator` returns `(input, "")` when there is no `__` (StringUtils.java:402-409). A versioned name
    is valid as long as its version part is non-empty.

  I proved it against the real jar with a Java probe that calls Flyway's own `ResourceNameParser` and `startsAndEndsWith`.
  The probe source is kept at `/home/matt/Development/helio/.concertino/scratch/HEL-1996/FlywayNameProbe.java`. It printed:

  ```
  V155__a.sql scanned=true valid=true prefix=V version=155
  V155__b.SQL scanned=true valid=true prefix=V version=155
  V155__.sql  scanned=true valid=true prefix=V version=155
  V155.sql    scanned=true valid=true prefix=V version=155
  ```

  All four are resolved as version-155 migrations. `CompositeMigrationResolver.checkForIncompatibilities` (lines 85-97)
  then throws `Found more than one migration with version 155` for any two of them, which is the HEL-1991 outage.

  I ran the guard against three temp trees. Each held `V1__init.sql`, `V155__a.sql`, and one of `V155__b.SQL`,
  `V155__.sql` or `V155.sql`. The guard printed `OK: no duplicate migration versions` with exit 0 on all three. `--ref`
  shares the same `parseVersion`, so it misses these names too.

  This directly falsifies design.md D2 ("That direction is safe: it reports a false clash, and never misses a real
  one") and violates Standing Constraint C5 ("No fail-open path"). The fix is cheap, and it does not loosen anything
  that matters.

### Verdict: REFUTE

### Change Requests

1. `scripts/check-migration-versions.mjs:23`: widen `VERSIONED` to accept every name Flyway 10.20.1 resolves as a
   versioned SQL migration under the default config:
   - case-insensitive `.sql` suffix;
   - description optional, so both `V155__.sql` and `V155.sql` are matched.

   One shape that works is `/^V(\d+(?:[._]\d+)*)(?:__.*)?\.sql$/i`. Keep the `V` prefix case-sensitive, because Flyway's
   `startsWith` is case-sensitive. Keep non-`.sql` files ignored, so `V5__x.txt` must still parse as `null`. Make sure
   `V153___x.sql` still resolves to 153.

2. `scripts/check-migration-versions.selftest.mjs`: add pure-function cases where `V155__a.sql` clashes with each of
   `V155__b.SQL`, `V155__.sql` and `V155.sql`. Add at least one CLI subprocess case, default mode or `--ref`, holding an
   upper-case-suffix duplicate. Commit a red run of these cases against the current regex as
   `evidence/red-flyway-name-forms.txt`, with the red first (C3).

3. `design.md` D2: correct the parse rule to match the widened regex. Remove or qualify "never misses a real one",
   and cite the Flyway source (`StringUtils.startsAndEndsWith`, `ResourceNameParser.stripSuffix`/`splitAtFirstSeparator`).
   Update the spec's requirement text (`V<version>__<description>.sql`, "non-`.sql` files ignored") so the suffix is
   case-insensitive and the description optional.

### Non-blocking notes

- `walk()` uses `isDirectory()` from `withFileTypes`, so a symlinked subdirectory under `db/migration` is not descended.
  No such symlink exists today. A one-line comment or an `fs.statSync` follow would close it.
- Flyway also resolves Java-based migrations (`db.migration.V<n>__*` classes). Helio has none, so this is out of scope.
- An mtime-free, self-authenticating basis was used throughout: Flyway source line numbers, probe output, exit codes.
