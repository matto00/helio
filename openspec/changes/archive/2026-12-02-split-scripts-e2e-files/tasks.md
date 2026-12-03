## Standing Constraints

- [C1] Read `openspec/changes/split-scripts-e2e-files/driver-brief.md` before starting; every constraint in it binds
  (no .env reads, quoted heredocs, no pkill/pgrep, jest 3 / Playwright 2 workers total + nice -n 19, Bash timeout
  600000, scratch only in the main checkout's `.concertino/scratch/HEL-1946/`, lane DB `helio_hel1946` exported in the
  same command for any server/Playwright/DB run, no deploy/release/sync, no session link, never the parent epic's id).
- [C2] Structure only: code and tests move verbatim (design D2-D4). A bug found while splitting is reported to the
  orchestrator for follow-up triage, never fixed inline.
- [C3] Base evidence (Playwright lists, script CLI outputs, selftest case lists, export lists, line counts) is
  captured and committed BEFORE any source edit (design D5a, D6a). This replaces red-first for this refactor.
- [C4] Name-pinned reads are searched before each file moves (design D2); a guard is never blinded. If a split cannot
  satisfy a guard, stop and escalate.
- [C5] `e2e/support/db.cjs` is never edited. The two JSON data fixtures are not split (design D1).
- [C6] Declaration-level parity per design D5(e): both sides flattened RECURSIVELY through describe/loop/`try`/
  case-group wrappers to leaf statements, each keyed by its source-text scope chain; the (scope chain, leaf) multisets
  are equal except the pre-declared allowed differences (1)-(4) and the donor/receiver accounting of D5(e); `expect(`
  counted over test, hook and helper bodies; shown green on one single-describe spec and on the credential selftest's
  `try` split, and red on one moved-helper mutation.
- [C7] A selftest or guard that reads source text by path pins that text to the files it actually reads (design D2):
  for the credential guard, after option R the harness reads the entry PLUS its modules (C8); for
  `check-schema-drift.selftest.mjs`, its absence check is repointed to entry+modules and proven red. No new module
  ever value-imports an entry.
- [C8] Driver ruling (2026-12-02): the credential guard split uses design D2 option R (retarget `runMutatedScript`
  across entry+modules; the mutated module directory is removed by exact path, never a pattern). The final-gate
  skeptic re-runs the full mutation set against base and head.

- [C9] DRIVER ruling (not owner), 2026-12-02: hel1780 uses seed-returns-object; test bodies, `featurePass` and
  `openShared` byte-identical; seeded world unchanged; the moved hook body is the one listed changed leaf.
## 1. Base evidence

- [x] 1.1 `cd frontend && nice -n 19 npm ci`; root `npm ci` if root `node_modules` is missing or stale.
- [x] 1.2 `git ls-files 'scripts/**' 'e2e/**' | xargs wc -l` -> `evidence/line-counts-before.txt`.
- [x] 1.3 Playwright `--list` JSON reduced lists for dev and `HELIO_E2E_PROD_BUILD=1` (design D5a) ->
      `evidence/list-before-*.txt`.
- [x] 1.4 Script CLI outputs + exit codes (design D6a) -> `evidence/cli-base/`; selftest case lists and exit codes
      for every selftest touched -> `evidence/selftest-base.txt`; export-name lists of every split module ->
      `evidence/exports-base.txt`; `node scripts/e2e-shard.mjs plan 8` -> `evidence/plan-base.txt`.
- [x] 1.5 Name-pin and source-reading-pin search for every file in scope (design D2) -> `evidence/name-pins.txt`.
- [x] 1.6 Commit the base evidence.

## 2. Scripts (design D2, D6)

- [x] 2.1 Split `check-no-credential-in-agent-surface.mjs` and its selftest per design D2 option R (driver ruling:
      retarget the harness; mutated module directory removed by exact path; every existing case still kills, a
      missing find string still throws, at least one new moved-code mutant killed ->
      `evidence/credential-harness-resolution.txt`, `evidence/mutant-check-no-credential.txt`).
- [x] 2.2 Split `check-schema-drift.mjs` (repoint its selftest's source read, prove red per D2), `check-openspec-hygiene.selftest.mjs`, `check-dependabot-groups.mjs`.
- [x] 2.3 Split `e2e-shard.mjs` and `e2e-shard.selftest.mjs`.
- [x] 2.4 Per script: CLI parity vs base, selftest parity, one moved-code mutant killed, isolation-test transcript for
      hook-invoked scripts; commit.

## 3. e2e support modules (design D3)

- [x] 3.1 Split the 7 support `.ts` modules with facades at the original paths; module state kept in one module.
- [x] 3.2 Split `userCleanup.selftest.mjs` and `stateContrast.selftest.mjs` (D2 selftest rule, mutant per selftest).
- [x] 3.3 `npm run check:e2e-types`, exports compare; commit.

## 4. e2e specs (design D4)

- [x] 4.1 Serial / shared-state check per spec -> `evidence/serial-check.txt` (batch A recorded).
- [x] 4.2 Split the 36 specs into `<stem>-<part>.spec.ts` in batches of about 6, committing each batch.
      Done so far: spec batch A (12): hel1023, hel1090, hel1172, hel1305, hel1306, hel1311, hel1398, hel1444, hel1572,
      hel1573-motion-grid-chart, hel1574, hel1575-dashboard-tabs-warm-and-palette (evidence/spec-batches.txt).
      Spec batch B (12): hel1579, hel1582-fit-and-touch, hel1582-motion-and-states, hel1584, hel1585, hel1608,
      hel1615, hel1631, hel1632, hel1656, hel1683, hel1733-drafts (evidence/spec-batches.txt).
      Spec batch C (12): hel1734, hel1735, hel1744, hel1746, hel1756, hel1773, hel1786, hel1791, hel1794, hel588, hel773
      (evidence/spec-batches.txt). hel1780-shared-dashboard-panel-features resolved by driver ruling C9 (beforeAll body moved to a support function, spec stays one file, evidence/hel1780-region-diff.txt).
- [x] 4.3 Repoint working references to removed spec names; comment-only edits elsewhere; zero-hit grep for every
      removed full file name outside the archive and this change, synthetic fixture strings listed and untouched
      (design D4) -> `evidence/old-name-grep.txt`.
      Done for the 35 removed names (references repointed, evidence/old-name-grep.txt); hel1780 keeps its name (not removed).

## 5. Proof and weights (design D5, D7)

- [x] 5.1 Lists after; multiset compare -> `evidence/list-compare.txt`.
- [x] 5.2 AST body + scope-chain proof -> `evidence/scope-proof.txt`; mutation red -> `evidence/scope-proof-red.txt`.
- [x] 5.2a Declaration-level parity over every split file (design D5e) -> `evidence/decl-parity.txt`; green on a
      single-describe spec split and on the credential selftest's `try` split -> `evidence/decl-parity-green.txt`;
      red on a moved helper -> `evidence/decl-parity-red.txt`. Result: 31 unmatched differences, all in the credential selftest (C8 harness retarget, `getFailures()` counter, `selfPath`), reported to the driver; every other file zero or allowed.
- [x] 5.3 Exports compare -> `evidence/exports-compare.txt`.
- [x] 5.4 Regenerate `e2e/shard-weights.tsv` with `weights --list` over 5 counting 8-leg main runs; plan 8 before vs
      after with per-leg totals and spread -> `evidence/weights.txt`.
- [x] 5.5 Line counts after: nothing over 400 except the two JSON fixtures -> `evidence/line-counts-after.txt`.
- [x] 5.6 Lint, typecheck, `check:e2e-types`, format:check, every touched selftest, pre-commit hook green.
- [x] 5.7 Full e2e suite once (2 workers total, lane DB, servers via start-servers.sh), failures compared with C11 by
      title -> `evidence/e2e-full.txt`; stop servers by script.
- [x] 5.8 Write `files-modified.md`; commit.

## 6. Orchestrator (not the executor)

- [x] 6.1 Record the search for other open split tickets for in-scope files (ticket relations; local follow-up
      records; the limitation that no run agent can search Linear) in `evidence/related-split-tickets.txt`, and raise
      the driver escalation listing HEL-1849 and anything found, without closing or trimming any ticket.
