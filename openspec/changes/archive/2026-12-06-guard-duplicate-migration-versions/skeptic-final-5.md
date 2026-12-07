## Skeptic Report — final gate (round 5, skeptic-final-5.md)

Reviewed HEAD `5d39b5a97fb936ece34df46d2979fe2dddd46524`. Diff base resolved live: `2d8b6844b` (origin/main). No servers
and no database were started. No mutation was left in the tree (`git status --short scripts` is empty).

### What I verified (with evidence)

- **Round-4 REFUTE is fixed.** I re-ran the current check on the trees round 4 used (`skeptic4/roots/{rcase,rdup,rspace}`,
  which Flyway refuses). Each is now exit 1 and names the `R__` files as unrecognised, with "repeatable (R__) migrations
  are not supported by this check until description-clash checking exists". `bzero`, `vzero` and `vsubdup` are still red.
  The spec, design D2/D6, the script header and the probe addendum now describe R__ as unsupported. D6's stale line is
  corrected.
- **AC1 / AC4.** `npm run check:migration-versions` on the real tree gives exit 0. `--ref 3a4d75ab3` gives exit 1, names
  `V153__cap_api_token_expiry.sql` and `V153__oauth_states_binding_and_pkce.sql`, and prints "next free version: V154".
  An unknown ref gives exit 1 and names the ref. Persisted:
  `/home/matt/Development/helio/.concertino/runs/HEL-1996/evidence/.concertino/scratch/HEL-1996/skeptic5/gates.txt`.
- **AC1 wiring.** Both steps are in the `frontend` job (ci.yml:171-172). `frontend` is in `ci-complete.needs`
  (ci.yml:942). The workflow runs on `pull_request: main` and on `push: main`.
- **AC2 (owner ruling tree-check-only).** The gap is stated in design D4, in the ci.yml comment and in the script
  header. Each says it is not closed for human merges, that the push-to-main run detects the duplicate, and that CON-287
  will cover lane merges. All three are consistent.
- **AC3 and the mutations (re-run by me).** I ran both selftests with TMPDIR pinned. 14 and 14 cases pass, each exit 0.
  I then ran two mutations on a scratch copy of the scripts, never in the tree:
  - (A) `findUnrecognised` returns `[]`: 9 forms cases go red through the CLI subprocess, including all four R__ cases.
  - (B) `findClashes` returns `[]`: 19 cases go red, including the CLI default mode, `--ref`, and the non-ASCII `--ref`
    case.
  Persisted: `/home/matt/Development/helio/.concertino/runs/HEL-1996/evidence/.concertino/scratch/HEL-1996/skeptic5/mutation.txt`.
- **Name-form edge cases I checked by reasoning.** Unicode digits (Java `BigInteger` accepts them), `.ſql` (Java
  upper-cases `ſ` to `S`), and a symlinked subdirectory all fail closed as unrecognised. They are not fail-open.
- **Fail-open probe: class-based migrations. NOT covered, and the docs say they are.** I used the real flyway-core
  10.20.1 jar with the real `org.flywaydb.core.internal.scanner.Scanner` (location `classpath:db/migration`, exactly as
  `Database.scala:26` sets it) and the real `CompositeMigrationResolver`. A class `db.migration.V1__J extends
  BaseJavaMigration` on the classpath, next to `db/migration/V1__a.sql`, gives:
  `RESULT: Found more than one migration with version 1 | Offenders: ... (JDBC) | ... V1__a.sql (SQL)`.
  The control without the class resolves cleanly. Persisted:
  `/home/matt/Development/helio/.concertino/runs/HEL-1996/evidence/.concertino/scratch/HEL-1996/skeptic5/java-probe.txt`.
  Such a class comes from a source file anywhere in the backend sources (for example
  `backend/src/main/scala/db/migration/V1__J.scala`, package `db.migration`), never from the resources directory.
  On a tree holding `backend/src/main/resources/db/migration/V1__a.sql` plus that source file,
  `check-migration-versions.mjs --root` gave `OK: no duplicate migration versions`, exit 0. I ran it twice with the same
  result. Persisted:
  `/home/matt/Development/helio/.concertino/runs/HEL-1996/evidence/.concertino/scratch/HEL-1996/skeptic5/java-check.txt`.
  Helio has no class-based migration today: `git ls-tree -r HEAD` has no `db/migration` path except the resources
  directory. So this is latent. But it is a tree that Flyway refuses to start on and that the check passes, and the docs
  claim the opposite:
  - `scripts/check-migration-versions.mjs:24-26`: "...and the Java resolver. ... any other file under the migration
    directory fails as "unrecognised" so a future script or **Java-style migration cannot pass silently**". A Java/Scala
    migration is never a file under that directory, so the allowlist cannot see it.
  - `design.md` (the "Decision: fail-closed allowlist" paragraph, about line 64): "That covers ... **a future Java-style
    or other-resolver addition**". About line 67: "Helio configures no other location, prefix, separator or suffix, so
    **the rule is exact for this configuration**". It is not exact: the same `classpath:db/migration` location also
    resolves `db.migration` classes, which share the V version space.

### Verdict: REFUTE

The owner's brief for this round says to REFUTE "a misstated gap, a stale doc claim, or any fail-open path (a tree
Flyway refuses to start on that the check passes)". The class-based migration case is both. I reproduced it twice
against the real Flyway scanner and resolver. Every other finding is clean. The fix is small, and it can be docs only.
Under C7 this REFUTE escalates. My recommendation for the owner is option 1 below.

### Change Requests

1. **Choose one of these, as an owner call:**
   - **(a) State the gap. This is docs only and the minimum.** In `scripts/check-migration-versions.mjs:23-26`, remove
     "or Java-style migration" from the "cannot pass silently" claim. Add that class-based migrations (Java or Scala
     classes in package `db.migration`, which Flyway's `ScanningJavaMigrationResolver` finds at the same
     `classpath:db/migration` location and in the same V version space) are not checked, and that helio has none.
     In `design.md` D2, fix "a future Java-style or other-resolver addition" and "the rule is exact for this
     configuration" the same way. Add a one-line Non-Goal or Risk entry, and cite `java-probe.txt`.
   - **(b) Fail closed on them.** Also fail when any tracked backend source declares `package db.migration` (or lives
     under a `db/migration` path outside the resources directory). Name the file and say class-based migrations are
     unsupported. Add a CLI selftest case and a mutation, as for R__.
2. Whichever option is chosen, `evidence/flyway-name-forms-probe.txt` should record the class-based row (V sql plus a
   `db.migration` class with the same version is refused). The probe output persisted above is reusable.

### Non-blocking notes

- Carried over from round 4: a same-basename duplicate in two subdirectories prints the basename twice. A B-only clash
  still suggests "next free version: V<n>".
- `PASS name forms: ... non-.sql and bare V are ignored` (pure `parseVersion`) reads oddly next to the fail-closed CLI
  behaviour. It is accurate for the pure function only.
