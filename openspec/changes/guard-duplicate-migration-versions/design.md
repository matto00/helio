## Context

- Flyway loads only `classpath:db/migration` (`backend/.../persistence/Database.scala:26`) and scans it recursively.
  Today the directory holds 150 files, all plain integer `V<n>__*.sql`. Versions have gaps (V138-139, V142-143), and
  the highest is `V154`. Flyway 10.20.1's `MigrationVersion` reads `_` as `.`, parses each part as a BigInteger and
  pads with zeros when comparing. The design-gate skeptic verified this against the Flyway source.
- Merge-time facts (read-only `gh api`, 2026-12-06): no classic branch protection on `main` (404). Ruleset 14964282
  "main - no delete" requires `ci-complete` with `strict_required_status_checks_policy: false`, so a PR does not have
  to be up to date with main to merge. The repo is user-owned, so no merge queue.
- `ci.yml` runs on `pull_request: main` (on the merge ref `refs/pull/N/merge` as computed when the run was
  triggered) and on `push: main`. `ci-complete` needs `[frontend, backend, security, e2e, e2e-prod-build,
  docker-image]`.
- Existing guard pattern: `scripts/check-<name>.mjs` exporting pure functions plus a CLI, and a
  `.selftest.mjs` that asserts on the reason text (e.g. `check-cloud-run-cpu.selftest.mjs`). CI-only guards are
  wired as steps in the `frontend` job (HEL-913/HEL-846 precedent) without touching `.husky/**`.

## Goals / Non-Goals

**Goals:** a required check that fails on a tree holding two Flyway-equal migration versions, names the files and
the next free version, can scan an arbitrary committed ref, and is proven red on the V153 reproduction.

**Non-Goals:** closing the race for human merges (D4); editing the concertino auditor (CON-287); any repo setting.
Also NOT guarded (known forms, not a complete model of Flyway):
- **Class-based migrations**: Java or Scala classes in package `db.migration`, which Flyway's
  `ScanningJavaMigrationResolver` finds at the same `classpath:db/migration` location, in the same V version space. A class
  `V1__J` next to `V1__a.sql` is refused by Flyway ("Found more than one migration with version 1") and the check passes
  it (`/home/matt/Development/helio/.concertino/runs/HEL-1996/evidence/.concertino/scratch/HEL-1996/skeptic5/java-probe.txt`
  and `java-check.txt`, the skeptic's probe). The check reads files only. Helio has no such class today.
- **Repeatable `R__` migrations**: refused outright (every `R__` file fails as unrecognised) because
  description-clash checking is deferred to a follow-up, to be raised at Delivery triage.

## Decisions

**D1. One tree-level rule covers both halves of AC1.** On a `pull_request` run the checkout is the merge ref, which is
base plus head. A branch that adds `V153__x.sql` when base already has `V153__y.sql` produces a merge ref holding both,
which is exactly "two files in the merged tree share a version". So one rule ("no two versioned files share a
version") enforces both. No separate base-diff mode: it would add a code path that a full-depth fetch must feed
(`actions/checkout` fetches depth 1) and would catch nothing the tree rule misses. If the branch adds a file with the
very same name as one on base, git merges them as one path (or conflicts), so that is not a Flyway duplicate.

**D2. Flyway-equal comparison and the name allowlist.** Parse `^V(<ver>)(__<description>)?\.sql$` where `<ver>` is digits separated by `.`
or `_`, the `V` is case-sensitive, the `.sql` suffix is case-insensitive and the description is optional. This is
Flyway 10.20.1's real rule under helio's config (`Database.scala` sets only the location): `StringUtils.startsAndEndsWith`
(the scanner filter) uses a case-sensitive `startsWith` for the prefix and an upper-cased `endsWith` for the suffix,
`ResourceNameParser.stripSuffix` does the same, and `splitAtFirstSeparator` returns the whole stem as the version when
there is no `__`. So `V155__a.sql`, `V155__b.SQL`, `V155__.sql` and `V155.sql` are all version 155
(`evidence/flyway-name-forms-probe.txt`, run against the real jar). Compare as lists of BigInt with trailing zero
components dropped. That is how Flyway's `MigrationVersion` compares, so `V153`, `V0153` and `V153_0` clash.
**The SQL resolver is not the only one.** `CompositeMigrationResolver` (lines 69-78) also registers
`ScriptMigrationResolver` (a `V` name with a `.cmd/.bat/.ps1/.py/.sh/.bash` suffix in any case, or with no extension,
is a versioned SCRIPT migration in the same version space as `V...sql`), `ScanningJavaMigrationResolver`, and every
plugin `MigrationResolver`: `META-INF/services/org.flywaydb.core.extensibility.Plugin` registers
`BaselineMigrationResolver`, so `B<version>[__desc].sql` is a baseline migration. A baseline is its own version space
(`BaselineResolvedMigration.canCompareWith` compares B only with B), so `V155` and `B155` coexist but `B155` twice is
the same "more than one migration with version 155" failure. The full-resolver probe
(`evidence/flyway-name-forms-probe.txt`, the real `CompositeMigrationResolver` of flyway-core 10.20.1) shows: V sql +
V script, V sql + extensionless V, V sql + `.PY`, B + B, and repeatable pairs with the same description
(`R__a.sql` + `R__a.SQL`, the same `R__a.sql` in two subdirectories, `R__a_b.sql` + `R__a b.sql`: "Found more than one
repeatable migration with description a") all make Flyway refuse to start; V + B, repeatable pairs with different
descriptions, undo `U` pairs (no Community resolver), a lower-case `v`, `.txt`, `.bak` and `README.md` do not.

**Repeatable (`R__`) migrations are not supported (owner ruling).** They have no version, but they clash on their
description, which Flyway compares in a way that is easy to get wrong (case-insensitive suffix, `_` equal to a space,
across subdirectories). Description-clash checking is deferred: to be raised as a follow-up at Delivery triage (not
filed by this change). Until it exists every `R__` file fails as unrecognised, with a message saying repeatable
migrations are not supported by this check. Helio has none today.

**Decision: fail-closed allowlist.** The check understands exactly `V<version>[__desc].sql` (clash space V) and
`B<version>[__desc].sql` (clash space B). The prefix is case-sensitive and the `.sql`
suffix case-insensitive, as in Flyway; the regex `i` flag is not used. Any other file under the migration directory,
at any depth, fails with "unrecognised file(s)" naming it. That covers Flyway's script migrations and B names with
another suffix, which this check cannot compare and so must not pass silently. It does NOT cover class-based
migrations (see Non-Goals). It is deliberately stricter than Flyway for names Flyway ignores (`README.md`, `.txt`, `.bak`,
lower-case `v`, `U` undo): a stray file in that directory is a smell, and the owner ruled fail-closed. Today's directory
holds 150 files, every one a plain `V<n>__<description>.sql`, no subdirectory and no other file
(`evidence/migration-dir-listing.txt`), so nothing newly fails and no exemption (such as a README) was needed; if a
legitimate non-migration file is ever required there, add it to the allowlist in the script deliberately. `V155_a.sql`
(invalid version) is unrecognised here and a name-format error in Flyway, not a duplicate. Helio configures no other
location, prefix, separator or suffix, so the file rules follow Flyway's for the files this check parses; if that ever
changes (a suffix, a location, a prefix), this regex must change with it. This is a file-name check, not a complete
model of Flyway's resolvers. Flyway's own duplicate check compares only adjacent sorted
entries, so it may miss a V duplicate with a B sorted between them; this check flags it, which is harmless.
"Next free version" = (highest first component in the tree) + 1, printed as `V<n>`.

**D3. Two input modes, one rule.**
- Both modes list the directory recursively, the way Flyway scans it, and compare on basenames.
- Default mode reads the directory from the working tree with a recursive `readdirSync`.
- `--ref <ref>` runs `git ls-tree -r --name-only <ref> -- backend/src/main/resources/db/migration/` through
  `execFileSync`, with no shell and no checkout. `ls-tree` prints full paths, so the script takes the basename
  before applying the `^V` regex. Without that the regex matches nothing and the check passes vacuously.
- Both modes fail closed:
  - `git` failing (e.g. an unknown ref) fails, naming the ref;
  - a listing with zero versioned migrations fails, naming the mode and the path. That outcome means the wrong ref
    or the wrong root was given; it never counts as a pass. `--ref` exists so CON-287's auditor-side guard can scan
the PR merged with current main. Exported pure functions: `parseVersion(name)`, `findClashes(names)`,
`nextFreeVersion(names)`, `formatFailure(clashes, next)`.

**D4. How the check sees the other merge, and the gap (owner ruling `tree-check-only`, 2026-12-06).**
- A PR's check sees whatever main held when its CI run was triggered: on a push to the PR, a reopen, or a
  merge-from-main push. GitHub computes the merge ref at that moment. A sibling that merges AFTER that run is not
  seen.
- `strict_required_status_checks_policy` is false, so the earlier green `ci-complete` stays valid and the second PR
  can still merge. **AC2 is therefore NOT closed for human merges**, and the PR body says so.
- What still catches it:
  - (a) The `push: main` run of the same check turns main's `ci-complete` red on the merge commit. That is
    detection, not prevention, but it names the files and the fix, so the cleanup is one rename.
  - (b) Any PR that merges main after the first merge re-runs CI on a fresh merge ref and goes red.
  - (c) Lane merges: CON-287 (filed by the driver) has the concertino auditor re-run project pre-merge guards,
    including this script via `--ref`, against the PR merged with current main right before
    `gh pr merge --match-head-commit`.
  - Until CON-287 ships, the lane-brief `git ls-tree origin/main` step stays.
- Closing the gap mechanically needs "require branches to be up to date" on the ruleset. The cost is a full CI
  re-run of every open PR after each merge. The owner declined that change.

**D5. Wiring.** `package.json`: `check:migration-versions` and `check:migration-versions:selftest`. `ci.yml`
`frontend` job: both steps next to the other CI-only guards. The `frontend` job is in `ci-complete.needs`, so the
check is required. No `.husky/**` change: that keeps the gate-chain-change requirements out of scope, and
`check:precommit-ci-parity` only requires hook checks to appear in CI, not the reverse. No new job, so
`check:ci-complete-needs` stays satisfied without an edit.

**D6. Selftest.** In-memory name lists for the pure functions, plus one throwaway git repo (in `os.tmpdir()`,
removed in `finally`) for `--ref` and unknown-ref. Cases:
- control: the real tree passes;
- the V153 reproduction is red, and its message names both files and `V154`. The name list is the real one from
  `git ls-tree 3a4d75ab3`, embedded in the selftest so it needs no git history;
- a recursive case: a duplicate inside a subdirectory is caught;
- an empty listing fails closed;
- the real CLI runs as a subprocess, in both default mode and `--ref` mode, so the CLI path is tested too;
- `V153`/`V0153` and `V153`/`V153_0` clash;
- `R__` files (any, including same-description pairs and subdirectory twins) and a non-`.sql` file fail as unrecognised;
  `V` and `B` with one version pass, two `B` with one version fail (forms selftest, CLI subprocess);
- three-way clash lists all three;
- `--ref` on a commit with a duplicate is red;
- `--ref` on an unknown ref is red, naming it.

Each case asserts on message text, never on exit code alone.

## Risks / Trade-offs

- AC2 is not closed for human merges (D4). This is an accepted, owner-ruled gap, recorded here and in the PR.
- The check guards the file forms it parses (`V…sql`, `B…sql`) and refuses the rest of the directory; it does not guard
  class-based `db.migration` migrations, and `R__` repeatables are refused until description clashes are checked
  (Non-Goals). A future class-based migration would need its own check.
- Child git processes inherit `GIT_DIR`, which matters inside hook runs (the HEL-657 trap). The selftest is CI-only,
  but it still clears `GIT_DIR`/`GIT_INDEX_FILE`/`GIT_WORK_TREE` in the env of every child git call.
- `--ref` reads from the local object database. A caller must fetch first. Documented in the script header.

## Planner Notes

- Self-approved: CI-only wiring in `frontend` (precedent HEL-913/846). Message format. BigInt parsing.
- Owner ruling 2026-12-06 (`tree-check-only`, recorded `escalation.answered`) fixes D4. CON-287 is cited, not re-raised.
