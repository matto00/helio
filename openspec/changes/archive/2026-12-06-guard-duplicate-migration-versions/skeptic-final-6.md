## Skeptic Report — final gate (round 6, skeptic-final-6.md)

Owner-scoped review (escalation answered "extend-final-gate", option (a) docs only). The scope was:
(1) the docs diff `5d39b5a97..dfdf1eca1` matches the probed Flyway behaviour, stops claiming exactness or completeness, and names the known unguarded forms;
(2) only comments and docs changed since 5d39b5a97, and both selftests pass. I also checked that the branch is current with origin/main.

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=task/migration-version-merge-guard/hel-1996`.
- **Reviewed HEAD:** `dfdf1eca191b180afa2a316e6aac50adc662073e`. There is one commit since 5d39b5a97 (`dfdf1eca1 HEL-1996 State that class-based and repeatable migrations are not covered by the check`).
- **Branch freshness:** after `git fetch origin main`, origin/main is `2d8b6844b`. `git merge-base --is-ancestor origin/main HEAD` printed UP_TO_DATE_WITH_ORIGIN_MAIN.
- **Files changed since 5d39b5a97:** `git diff --name-only` lists design.md, evidence/flyway-name-forms-probe.txt, specs/migration-version-guard/spec.md and scripts/check-migration-versions.mjs. Nothing else changed.
- **(2) Only comments changed in the code:**
  - Every changed line in scripts/check-migration-versions.mjs is a `//` comment line. Filtering the diff for non-comment lines returned nothing.
  - With comment lines stripped, the file has sha256 `e3259ffe…fcdd6a` at both 5d39b5a97 and HEAD.
  - `git diff --quiet 5d39b5a97..HEAD` on both selftest files printed SELFTESTS_BYTE_IDENTICAL.
- **(2) Selftests run fresh** (TMPDIR set to the briefed scratchpad, `nice -n 19`):
  - `check-migration-versions.selftest.mjs`: "check-migration-versions selftest passed", exit=0. This includes `PASS cli --ref 3a4d75ab3: the real V153 duplicate is red`.
  - `check-migration-versions.forms.selftest.mjs`: "check-migration-versions forms selftest passed", exit=0.
  - The check against the working tree printed "OK: no duplicate migration versions", exit=0.
  - `git status` shows no tracked mutation. Prettier `--check` passes on the changed design.md, spec.md and .mjs.
- **(1) Accuracy against the probe evidence.** I read `/home/matt/Development/helio/.concertino/runs/HEL-1996/evidence/.concertino/scratch/HEL-1996/skeptic5/java-probe.txt` and `java-check.txt`:
  - java-probe shows Flyway refusing a `db.migration.V1__J` class next to `V1__a.sql` with "Found more than one migration with version 1", with offenders (JDBC) and (SQL). With only `V1__a.sql` present there is no error.
  - java-check shows the check printing "OK … exit=0" on a tree holding `backend/src/main/scala/db/migration/V1__J.java` and `V1__a.sql`.
  - The new text in design.md (Non-Goals, D2, Risks), spec.md (Purpose and Requirement), the probe addendum and the script header all describe exactly this: Flyway refuses that pair and the check passes it. The `(JDBC, SQL)` attribution matches the offender lines. The addendum says "not re-probed", which is honest; it cites the skeptic's evidence.
- **(1) No exactness or completeness overclaim remains.** I grepped proposal.md, design.md, tasks.md, spec.md and the script for "exact", "complete", "every form", "cannot pass" and "fail(s) closed":
  - The old phrases "the rule is exact for this configuration" and "a future … Java-style migration cannot pass silently" are gone.
  - The remaining "exactly" hits are scoped correctly: design D1 says one tree rule is "exactly" the merged-tree clash; the script says it "understands exactly two FILE name forms".
  - The new text says plainly: "This is a file-name check, not a complete model of Flyway's resolvers" (design), "makes no claim to catch every form Flyway resolves" (spec), and "not a complete model of every Flyway resolver" (script).
- **(1) The known unguarded forms are named:**
  - Class-based `db.migration` migrations (Java or Scala, found by `ScanningJavaMigrationResolver`) are named in the design Non-Goals and Risks, the spec Purpose and Requirement, and the script header.
  - `R__` is described as refused, with description-clash checking deferred to a follow-up. This appears in the design Non-Goals and Risks and the script header; the spec already said repeatable migrations are not supported.

### Verdict: CONFIRM

### Non-blocking notes / gap list (follow-up, not REFUTE, per the owner's instruction)
- proposal.md "What Changes" and "Capabilities" still say "two Flyway versioned migrations in a tree" with no "file" qualifier. This is not an exactness claim, and the binding spec and design now scope it, but it could say "migration files" for consistency.
- The probe addendum and design cite the class-based evidence by an absolute path under `.concertino/runs/HEL-1996/…`. That location is durable, but it lives outside the repo, so a reader of the archived change cannot follow it from a clone. Consider copying `java-probe.txt` and `java-check.txt` into the change's `evidence/` dir at archive time.
- Follow-up already named by the change: description-clash checking for `R__` repeatables, and a check for class-based migrations if one is ever added.
- I did not hunt for new name forms, per the owner's instruction.
