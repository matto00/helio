## Skeptic Report — final gate (round 4, skeptic-final-4.md)

Reviewed HEAD `e40ae05960256c0a682da8c97d6950ba7d0908f0` (0 commits behind origin/main), diff base resolved live by
`resolve-review-base.sh` = `2d8b6844bcb2fdda0af50d27427071d083bc1ed4`. No servers, no database, no `.env` read.

### What I verified (with evidence)

- **Owner allowlist ruling implemented as written.** `scripts/check-migration-versions.mjs:34-37,58-60,129-145`: V and B
  regexes with case-sensitive prefix and `[sS][qQ][lL]` suffix, `R__...sql` repeatable, every other name fails as
  "unrecognised"; V and B are separate clash spaces (`findClashes`, `V:`/`B:` keys). No file in today's tree newly fails:
  `npm run check:migration-versions` printed `OK` (exit 0) and `--ref origin/main` printed `OK` (exit 0).
- **AC1 / AC4.** `--ref 3a4d75ab3` exits 1 and names both V153 files and `V154`.
- **Red first.** `ec66501a0` adds only the forms selftest, its `package.json` wiring and `evidence/red-allowlist.txt`; the
  script change lands in `e40ae0596`.
- **Both selftests run in CI.** `package.json` `check:migration-versions:selftest` = `node ...selftest.mjs && node
  ...forms.selftest.mjs`. `ci.yml` `frontend` job runs it, and `frontend` is in `ci-complete.needs` (line 942). Ran it:
  every case PASS, exit 0 (TMPDIR as briefed).
- **My own mutations (CLI path, restored; `git status` clean afterwards):**
  M1 `findUnrecognised` returns `[]`: the forms selftest fails 5 CLI cases (.sh, no extension, .PY, README.md,
  lower-case v), exit 1. M2 `findClashes` returns `[]`: 16 failures including the subprocess and `--ref` cases, exit 1.
  Raw output: `.concertino/scratch/HEL-1996/skeptic4/mutation.txt`.
- **Flyway equivalence for the version forms, re-probed against the real flyway-core 10.20.1 jar.** I made a recursive
  copy of the round-3 `Q.java` (the real `CompositeMigrationResolver`, default config). Raw output:
  `.concertino/scratch/HEL-1996/skeptic4/probe-out.txt`. Flyway refuses `V1`+`V1.0`, `V01`+`V1`, `V1_1`+`V1.1`, `V155__`+`V155__x`,
  `V155`+`V155__x`, `V1___x`+`V1__y`, `B1`+`B1.0` and the same `V155__a.sql` in two subdirectories. The check flags every
  one of these. `B155`+`V155` passes in both Flyway and the check.
- **AC2 gap statement** (script header, ci.yml comment, design D4): accurate. It says the PR run is not up-to-date-strict,
  that push-to-main detects the duplicate, and that CON-287 covers lane merges. Not re-raised, per the owner ruling.

### Verdict: REFUTE

One stable fail-open path in an allowlisted name form. I reproduced it twice: the probe, then a separate exit-code re-run
in `.concertino/scratch/HEL-1996/skeptic4/check-rerun.txt`. The docs also state the opposite of what the real jar does.

Real Flyway 10.20.1 `CompositeMigrationResolver`, recursive scan:

```
rdup:   s1/R__a.sql  s2/R__a.sql   -> "Found more than one repeatable migration with description a"
rcase:  R__a.sql     R__a.SQL      -> "Found more than one repeatable migration with description a"
rspace: R__a_b.sql   "R__a b.sql"  -> "Found more than one repeatable migration with description a b"
rcaseDesc: R__A.sql  R__a.sql      -> no error (description comparison is case-sensitive)
rdiff:  R__a.sql     R__b.sql      -> no error
```

`check-migration-versions.mjs --root <tree>` gives exit 0 and `OK: no duplicate migration versions` on all three
refused trees (rdup, rcase, rspace), each with `V1__base.sql` added.

So the check passes a tree that Flyway refuses to start on, and every file in that tree matches the allowlist. The
`.sql` suffix-case variant (`rcase`) is the same pattern round 2 refuted for `V`. The docs present the R__ pass as
Flyway-correct:

- script header line 32: "repeatable; no version, cannot clash";
- spec.md: "Repeatable (`R__<description>.sql`) files have no version and SHALL be accepted without comparison";
- design.md D2: "repeatable `R__` pairs (no version) ... do not [make Flyway refuse]";
- `evidence/flyway-name-forms-probe.txt` "rr": it only probed DIFFERENT descriptions, so it could not see this.

### Change Requests

1. `scripts/check-migration-versions.mjs`: give repeatables their own clash space, keyed the way Flyway keys them.
   Description = the name minus `R__`, minus the `.sql` suffix (case-insensitive), with `_` replaced by a space. The
   comparison is case-sensitive: `R__A` and `R__a` coexist. Fail when two files share a key, and name both files. Print
   a repeatable-specific line, not "next free version V<n>", since a version rename does not fix it.
   An acceptable alternative, if the owner prefers: drop `R__` from the allowlist. Helio has zero `R__` files today, so
   that also newly fails nothing. That changes an owner-ruled allowlist, though, so route it as an escalation, not a
   silent change.
2. Add selftest cases through the CLI subprocess, committed red first: `R__a.sql`+`R__a.SQL`, the same `R__a.sql` in
   two subdirectories, and `R__a_b.sql`+`R__a b.sql` are each red and name both files. `R__a.sql`+`R__b.sql` and
   `R__A.sql`+`R__a.sql` pass as controls. Record a mutation that disables the new rule and turns these red.
3. Correct the docs to match: script header line 32, spec.md requirement text (plus a scenario), design.md D2 ("cannot
   clash" / "do not"), and `evidence/flyway-name-forms-probe.txt`. Add the same-description probe rows (my probe
   output above is reusable).
4. design.md D6 still says "`R__` files and a non-`.sql` file are ignored". A non-`.sql` file now fails as unrecognised.
   Fix the stale line.

### Non-blocking notes

- A same-basename duplicate in two subdirectories prints `V155__a.sql` twice, because the check compares basenames. It
  is correctly red, but the message would help more with the relative paths.
- For a B-only clash the message still suggests "next free version: V<n>", which is not the fix for a baseline clash.
