## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 6240aa146ab286a43be3b70954845f6253cf0d4c (change dir untracked). All trials ran on my own copies in
`.concertino/scratch/HEL-2314/tmp/sk/`, npm 10.9.9 unless stated, `--ignore-scripts`.

### What I verified (with evidence)

- **Scratch inputs.** Locks and manifests equal `HEAD` and `2eb51e7be` by sha256. One exception: scratch
  `main/package.json` predates #1608 and lacks the two `check:test-rules` scripts. That does not affect dependencies; I
  used `HEAD`'s file for the `npm ci` trials.
- **Table in design.md.** Reproduced in full. `npm ci` (dry run): main 0, #1615 1 ("lock file's brace-expansion@1.1.22
  does not satisfy brace-expansion@2.1.8"), both without the override 0. `npm ls --package-lock-only --all`: main 1 and
  #1615 1 (`invalid: brace-expansion@1.1.22 .../minimatch/node_modules/brace-expansion`), both without the override 0.
  `frontend/` and `helio-mcp/` are 0 everywhere.
- **Cause (free slot).** Controlled test on a three-package fixture: same override, same nested 1.1.22, and only the
  top-level slot differs. Slot free: `npm ci` exits 0. Slot taken by 5.1.6: exits 1 with the same error. #1615's lock
  has the hoisted 5.1.6 and main's has no top-level entry; typescript-eslint is 8.56.1 against 8.77.0.
- **Removal is safe.** GitHub's advisory list for brace-expansion: 1.x fixes are 1.1.16 to 1.1.21, none above. `npm audit`
  on root without the override: 0 findings. Positive control with 1.1.16 in that slot: exit 1, five advisories.
  `audit-ci` passes for `frontend/` and `helio-mcp/`, and the root audit log shows a pass.
- **No lock change.** `npm install --package-lock-only` without the override: byte-identical.
- **The check.** Three trees take 0.76 s. `NODE_ENV=production` without an explicit include exits 0 on main (a false
  pass, as the design warns); with `--include=dev` it exits 1, also with `npm_config_omit=dev` and when started through
  `npm run`. A corrupt or absent lock exits 1 with `error.code` ENOLOCK and no `problems`, so the "non-zero without a
  listed problem" rule is needed. npm 11.21.3 reports nothing on either tree, `ls` or `ci`.
- **Runbook text.** Plain `npm install` leaves the lock unchanged and the mismatch in place. Deleting the entry and
  running `npm install` gives 2.1.8 and `ls` 0, lock-only and with an installed tree. `npm update brace-expansion` takes
  1.1.16 to 1.1.22 without an override.
- **Wiring.** `check:dependabot` is in the `frontend` job (ci.yml:127), after root `npm ci`. The hook/CI parity guard only
  looks at hook scripts missing from CI, so a CI-only check does not trip it.
- **Ticket coverage.** Cause reproduced (design.md); override removed, advisory cleared (2.1, 2.4); cheap check
  (1.1, 3.1); bundle installs (2.3); docs (3.2). No scope drift, placeholders or contradictions found.

### Stated selection criterion

"Forcing 2.x would change the tree, put `minimatch` on a major it does not ask for, and gain nothing." (removal over
forcing) and "It is faster, but it has to repeat npm's rules for nested, versioned and `.` overrides, and semver, and
would be wrong in cases nobody sees." (asking npm over own range code)

### Verdict: CONFIRM

### Non-blocking notes

1. The spec has a scenario for "npm is missing", but the self-test list in design decision 4 covers only the unreadable
   lock file. Add a case with a `PATH` that has no `npm`, asserting the reason text.
2. A broken lock comes back as "This command requires an existing lockfile" (ENOLOCK), even when the file exists but does
   not parse. Print the directory with it.
3. Task 3.2 must also change step 2 ("then regenerate the lockfile") and step 3 ("Regenerate lockfiles after any
   `overrides`/version change: npm install") of the manual triage runbook. Those steps are the wrong advice that led
   here; adding text beside them would leave the page contradicting itself. Step 3 also omits `helio-mcp/`.
4. Task 2.2's `evidence/green.txt` should show that all three directories were checked, so have the script print the
   directories or a count.
5. #1615 lists audit-ci, jest, prettier and other bumps, so it can still be red after this. The design says so; the PR
   text should too, rather than claim the bundle goes green.
