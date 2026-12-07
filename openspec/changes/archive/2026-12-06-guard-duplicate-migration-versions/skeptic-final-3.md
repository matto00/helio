## Skeptic Report — final gate (round 3, skeptic-final-3.md)

Reviewed HEAD 0443165281375f88e7d0187d9926919cec33e5d8. The review base was resolved live with `resolve-review-base.sh`: 2d8b6844bcb2fdda0af50d27427071d083bc1ed4 (origin/main). The branch has 5 commits on top of it.

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=task/migration-version-merge-guard/hel-1996`.
- **AC1 (required check, tree rule):** the guard runs as steps of the `frontend` job (ci.yml, after line 165). `frontend` is in `ci-complete.needs` (ci.yml:942), and `npm run check:ci-complete-needs` printed OK. A PR run checks out the merge ref, so the single "no two versioned files share a version" rule covers both halves of AC1.
- **AC2:** the gap is stated in ci.yml, in the script header and in design.md D4, matching the owner ruling `tree-check-only`. I did not object to it, as instructed.
- **AC3 (red on V153 and mutation):** I re-ran everything myself.
  - The selftest is green: 28 PASS, exit 0.
  - The real tree passes (exit 0).
  - `--ref 3a4d75ab3` goes red and names both V153 files and `V154` (exit 1).
  - An unknown ref fails and names the ref (exit 1).
  - My own mutation used a different site from the executor's. In a `git clone --shared` scratch copy (`.concertino/scratch/HEL-1996/skeptic3/mut`), I changed `run()`'s `if (clashes.length > 0)` to `if (false && ...)`. The selftest went red on 6 checks, including the CLI subprocess cases, the `--ref` cases and the real `--ref 3a4d75ab3` case (exit 1). So the C6 path is exercised.
  - The worktree is unchanged: `git status` shows only the expected tasks.md edit and the untracked reports.
- **AC4 (message names files and next version):** the `--ref 3a4d75ab3` output above names both files and `V154`.
- **Flyway name-form claims (D2, script header, spec):** I checked these against the real flyway-core 10.20.1 jar and its sources jar from the coursier cache.
  - The executor's probe copy of `SqlMigrationResolver.java` is byte-identical to the sources jar.
  - `SqlMigrationResolver` itself adds only the V and R prefixes. That narrow statement is true.
  - The conclusion drawn from it is false. `CompositeMigrationResolver`, at lines 69-78 of the sources jar, registers three more resolvers by default:
    - `ScriptMigrationResolver`. Its file types are `cmd, bat, ps1, py, sh, bash`, matched case-insensitively. On non-Windows it also accepts extensionless files (`isNotScriptFile`). It resolves `V`-prefixed files as versioned SCRIPT migrations.
    - Every plugin `MigrationResolver`. `META-INF/services/org.flywaydb.core.extensibility.Plugin` in flyway-core-10.20.1.jar registers `org.flywaydb.core.api.migration.baseline.BaselineMigrationResolver`, which resolves `B`-prefixed `.sql` files.
    - `ScanningJavaMigrationResolver`.
  - Empirical probe: `.concertino/scratch/HEL-1996/skeptic3/probe/org/flywaydb/core/internal/resolver/Q.java`.
    - It builds the real `CompositeMigrationResolver` with default `ClassicConfiguration`, which matches `Database.scala`'s config apart from the location.
    - It feeds a directory through the resource filter copied verbatim from `Scanner.getResources`.
    - It runs `nice -n 19 java` against flyway-core-10.20.1.jar.

    | Files | Real Flyway 10.20.1 | `check-migration-versions.mjs` |
    |---|---|---|
    | V155__a.sql + V155__b.sql (control) | `Found more than one migration with version 155` | red, exit 1 |
    | V155__a.sql + V155__b.sh | `Found more than one migration with version 155 ... (SQL) ... (SCRIPT)` | `OK`, exit 0 |
    | V155__a.sql + V155__b (no extension) | `Found more than one migration with version 155 ... (SQL) ... (SCRIPT)` | `OK`, exit 0 |
    | V155__a.sql + V155__b.PY | `Found more than one migration with version 155 ... (SCRIPT) ... (SQL)` | `OK`, exit 0 |
    | V1__init.sql + B155__a.sql + B155__b.sql | `Found more than one migration with version 155 ... (SQL_BASELINE)` | `OK`, exit 0 |
    | V155__a.sql + B155__b.sql | no error (`BaselineResolvedMigration.canCompareWith` only compares with B) | `OK`, exit 0 (correct) |
    | U155__a.sql + U155__b.sql | no error | `OK`, exit 0 (correct) |

    The check-side runs used `node scripts/check-migration-versions.mjs --root <scratch tree>`, with trees under `.concertino/scratch/HEL-1996/skeptic3/checkcases/`.
- **Today's tree:** every file in `backend/src/main/resources/db/migration` matches `^V\d+__.*\.sql$`. There are no Java migrations and no `db.migration` package. The fail-open is therefore latent, not live on main.

### Verdict: REFUTE

The check passes 4 trees that the real Flyway 10.20.1 refuses to start on, with the same `Found more than one migration with version N` error as HEL-1991. Design D2, the script header and the spec misstate why. They say a non-`.sql` file is "not a versioned migration", and that `B` names "cannot cause a duplicate". Both statements are false for flyway-core 10.20.1 with helio's default config. This is the fail-open path and the misstated gap that the brief told me to REFUTE.

### Change Requests

1. **`scripts/check-migration-versions.mjs:21-26` (`VERSIONED` and `parseVersion`): cover every resolver Flyway runs by default.**
   - The rule has to cover `V`-prefixed script migrations (suffix `.cmd|.bat|.ps1|.py|.sh|.bash`, case-insensitive, or no extension). These share one version space with `V…sql`.
   - It has to cover `B`-prefixed `.sql` baseline migrations. These form a separate version space: B only clashes with B, per `BaselineResolvedMigration.canCompareWith`.
   - Version and description parsing for the script names is the same as for SQL. Note that `ResourceNameParser.parse(filename, scriptSuffixes)` strips the suffix only when it is one of the script suffixes.
   - One option is to fail closed instead. Treat any file in the migration directory that is neither a `V…sql`, `R__…sql` or `B…sql` name nor a documented ignorable name as a failure ("unrecognised migration file"). Then a future script or Java-style addition cannot pass silently. Either way, choose deliberately and state the choice.
2. **`scripts/check-migration-versions.selftest.mjs`:** add CLI-subprocess cases taken from the probe table above. Each must be red before the fix and green after (red-first, C3):
   - V155 `.sql` + V155 `.sh`;
   - V155 `.sql` + extensionless `V155__b`;
   - V155 `.sql` + `.PY`;
   - B155 + B155;
   - plus the negative control V155 `.sql` + B155 `.sql`, which must pass.
3. **`design.md` D2, the `spec.md` requirement text ("Repeatable (`R__`), undo, baseline and non-`.sql` files SHALL be ignored") and the script header comment:** correct the claims.
   - Undo `U` is ignored. That is correct: no undo resolver exists in Community.
   - Baseline `B` and versioned script migrations are resolved, and they can clash.
   - Cite the `CompositeMigrationResolver` lines 69-78 and the `META-INF/services` plugin registration as the evidence.
   - Update `evidence/flyway-name-forms-probe.txt`. Its probe calls only `StringUtils.startsAndEndsWith` and `ResourceNameParser.parse` with the SQL suffixes, so it cannot see the other resolvers. Re-probe through the real `CompositeMigrationResolver`, as `Q.java` above does.

### Non-blocking notes

- The duplicate check in `CompositeMigrationResolver.checkForIncompatibilities` compares only adjacent sorted entries. If a `B` migration sorts between two equal-version `V` migrations, Flyway itself might miss that V duplicate. A stricter check flagging it is harmless; there is no need to mirror Flyway's blind spot.
- The `-z` listing, the recursive walk and the fail-closed paths (unknown ref, empty listing) all behave as claimed. The round-1 and round-2 fixes hold.
- C7: this is a REFUTE on the owner-granted last round. Per C7 it escalates, and the orchestrator owns that step.
