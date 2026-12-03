## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 7ac718671905ce190b3d61a332ab05d5da144f84 (planning artifacts untracked in the change dir).

### What I verified (with evidence)

- Spawn-cwd guard: `READY ambient=/home/matt/Development/helio branch=task/split-scripts-e2e-files/HEL-1946`.
- Scope count: `git ls-files 'scripts/**' 'e2e/**' | xargs wc -l` gives 54 files over 400: 9 under scripts/ (2 are the
  prod-share-data JSON fixtures), 9 under e2e/support/, 36 e2e specs. This matches design Context and D1.
- playwright.config.ts: the prod-build switch is `HELIO_E2E_PROD_BUILD` (line 38), not `PROD_BUILD`. `HELIO_E2E_SLOW`
  is not read by the config at all. It is a runtime `test.skip(...)` inside the MAXIMAL test body in
  `e2e/support/hel1582Phone.ts:414-420`, so `--list` output is the same with or without it. testDir `./e2e` uses the
  default spec/test testMatch, so new `e2e/support/<stem>/*.ts` modules are not discovered as tests. webServer is the
  local fonts server only.
- C14 claim: `e2e/support/db.cjs:41-49` reads `process.env.DATABASE_URL ?? file.DATABASE_URL` and strips `^jdbc:`.
  Confirmed.
- scripts/e2e-shard.mjs: the `weights --list` signature, title-path attribution (`attributeFile`), median default for
  unknown files, `validateRunReports` (exactly 8 clean reports) and `WEIGHTS_PATH` resolved relative to
  `import.meta.url` all match D7 and the Risks section. CI artifacts `playwright-json-shard-*` have retention-days 14
  (ci.yml:773-776), which supports D7's escalate-if-unavailable fallback.
- Guards that walk e2e/: `check-e2e-user-cleanup.mjs` and `check-e2e-evidence-paths.mjs` walk recursively, so they
  will scan new subdirectories. The user-cleanup `EXEMPT` set pins `e2e/support/userCleanup.selftest.mjs` by exact
  path, but that selftest contains no `/api/auth/register` or `goto("/register")` site, so moved case modules will not
  trip it. ESLint globs (`**/*.{js,cjs,mjs}`, `**/*.{ts,tsx}`) are recursive. Root jest testMatch does not match
  `.mjs`, and `/e2e/` is ignored. The credential guard lists `scripts` and `e2e` as ACKNOWLEDGED_UNSCANNED top-level
  directories, so the new subdirectories do not change coverage classification.
- Pre-commit chain (`.husky/pre-commit`): matches design Context. `check:schemas:selftest` is not in the hook. It is
  CI-only (ci.yml:150).
- Source-text pins on the files being split. These matter for the change requests below:
  - `scripts/check-schema-drift.selftest.mjs:154-160` reads ONLY `scripts/check-schema-drift.mjs` and asserts that a
    regex for hardcoded `"form"`/`"divider"` comparisons is ABSENT.
  - `scripts/check-no-credential-in-agent-surface.selftest.mjs:276-288` (`runMutatedScript`) copies the ENTRY file's
    text to `scripts/.hel*-mutated-*.mjs`, applies an exact-once string replacement and runs the copy. Its find strings
    (lines 563-1208) live in the SURFACES table, `notesRoot`, the deliverySecret normalisation line, the needsText
    disjunction, the IGNORED_TOP_LEVEL tail and the entry guard. `selfPath` (line 37) re-spawns the selftest entry.
- Support modules register tests themselves: `hel1583-glass-nav.ts`, `modalScrollExtent.ts`, `hel1582Phone.ts`,
  `hel1733-draft-outputs-shapes.ts` and `hel1684-draft-structural.ts` all contain `test(`/`test.describe(` calls.
- The credential guard's OK line prints per-surface file counts, including `delivery-evidence` (openspec/**)
  (check-no-credential-in-agent-surface.mjs:969-975).
- Removed-name references: `scripts/check-e2e-prod-build-projects.selftest.mjs:49-63` uses
  `"hel1631-draft-mode.spec.ts"` as opaque synthetic fixture data. `.github/dependabot.yml:65` has a comment naming
  `hel1573-motion-grid-chart.spec.ts`.
- HEL-1849 (Linear): its split scope is `e2e/hel1794-viewer-read-only.spec.ts`, which is in the 36. Its scanning scope
  is correctly excluded as behaviour work.

### Verdict: REFUTE

The plan is close. Its structure, scope exclusion (D1), list parity and weights procedure are sound against ground
truth. But its central claim, "code moves verbatim, proven by D5/D6 instead of red-first", has evidence gaps that
would let a real behaviour change through. It also misses two name pins that the split silently blinds or that
constrain it.

### Change Requests

1. **Prove that all moved code is verbatim, not only spec test bodies (D5(b), D5(c), D6).** As written, D5(b)
   compares test bodies and scope chains keyed by title in spec files, and D5(c) compares only export NAMES of
   support modules. Three things are left uncovered:
   - (i) Tests registered inside the five support modules that call `test(`. One example is the `HELIO_E2E_SLOW`
     runtime skip at `e2e/support/hel1582Phone.ts:414-420`, which no `--list` can see.
   - (ii) Helpers, constants and `base.extend` fixtures that D4 moves from specs into `e2e/support/<stem>.ts`.
   - (iii) The bodies of every split support module, selftest and script. D5(b)'s `expect(` count also covers only
     test and hook bodies, so an assertion weakened in a moved helper would pass every listed proof.

   Required: add a declaration-level parity proof over EVERY split file (specs, support modules, the 2 support
   selftests, the 7 scripts). The multiset of whitespace-normalised non-import top-level statements at base must
   equal the union over the entry plus its new modules at head. The only allowed differences are an added `export`
   keyword and import/re-export lines, each listed. Extend D5(b)'s test-keyed comparison to test registrations inside
   support modules, keyed by the SOURCE text of the title expression plus the enclosing describe and loop headers
   (many titles are template literals). Count `expect(` over helper bodies too. Show it red on one mutation inside a
   moved helper.
2. **Fix the vacuous `check-schema-drift` selftest pin.** `scripts/check-schema-drift.selftest.mjs:157` checks for
   ABSENCE in the entry file only. Once code moves to `scripts/check-schema-drift/*.mjs`, it passes forever without
   looking at the moved code. It is also CI-only, so the hook and D6(c) never run it. D2's "shape the split around
   it, else escalate" does not resolve this, because any move blinds it. Name this pin in D2 and prescribe the fix:
   update the read to cover the entry plus every module of the split. That is a working-reference update, as the
   driver brief requires. Prove it red by planting `=== "form"` in a MOVED module so
   `npm run check:schemas:selftest` fails, then revert. Run that selftest explicitly in D6(b).
3. **State the constraints that the credential selftest's mutation harness puts on the split (D2).**
   `runMutatedScript` mutates the ENTRY file's text and fails unless each find string occurs there exactly once. So:
   - The SURFACES table, the `notesRoot` declaration, the deliverySecret normalisation line
     (`const normalized = value.toLowerCase().replaceAll("_", "-");`), the needsText disjunction, the
     IGNORED_TOP_LEVEL tail and the entry guard must all stay in `scripts/check-no-credential-in-agent-surface.mjs`.
   - A new module must never VALUE-import the entry, because the mutated copies in `scripts/` would then read the
     unmutated original. Wave 1's D1 has this rule; this design does not.
   - `selfPath` and `repoRoot` must keep resolving to the selftest entry and the repo root.

   Record a feasibility check that the entry can hold these and still be at most 400 lines (its header comment alone
   is about 200 lines). If it cannot, escalate at planning, not mid-execution.
4. **D6(a) "byte-identical" cannot hold for the credential guard as specified.** Its OK line counts
   `delivery-evidence` files (openspec/**). This change adds evidence and artifacts under openspec/ between the base
   capture (task 1.4) and the head run. Pre-declare the only allowed difference: the `delivery-evidence` count and
   the total, each differing by exactly the number of files added under `openspec/` since the base capture (from
   `git diff --name-only`). Otherwise the executor will have to rationalise a red parity check after the fact.
5. **D4's zero-hit grep needs a fixture exclusion.** `scripts/check-e2e-prod-build-projects.selftest.mjs:49-63` uses
   `hel1631-draft-mode.spec.ts` as opaque synthetic data, not as a reference. Under the current rule, the executor
   must edit selftest fixture data to reach zero hits. Exclude synthetic fixture strings explicitly, list them in
   `evidence/old-name-grep.txt` with that reason, and forbid editing them. `.github/dependabot.yml:65` is a
   comment-only edit; say so.
6. **Cover the uncovered AC with a task.** The AC "any other open split ticket for these files ... listed in an
   escalation for the driver" has no task in tasks.md. Add one: search Linear (read-only) for open tickets that name
   any in-scope file or a split of it, record them in `evidence/related-split-tickets.txt`, and hand the list
   (including HEL-1849) to the orchestrator for the driver escalation.
7. **Correct the D5(a) env variables.** Use `HELIO_E2E_PROD_BUILD=1` (playwright.config.ts:38), not "PROD_BUILD,
   whatever the config reads". Note that `HELIO_E2E_SLOW=1` only changes a runtime skip, so its `--list` adds no
   protection. The slow-lane gate is protected only by CR1's coverage of `hel1582Phone.ts`.

### Non-blocking notes

- `attributeFile` (e2e-shard.mjs) throws "ambiguous moved test" if a moved test's title path also exists in an
  unrelated current file. If D7 hits this, it is an escalation, not a hand edit. Worth one line in D7.
- Committed `evidence/*.txt` falls on the credential guard's `delivery-evidence` surface (deliverySecret). Captured
  selftest or mutant output that echoes a planted credential-shaped value will fail the hook loudly. Capture redacted
  output.
- D5(a)'s `--list` does not run globalSetup or webServer in list mode, so the "stop and report" hedge should not
  fire. Keep it.
- The CI `e2e-prod-build` job selects by `@prod-build` tag, not by file, so splitting hel1631, hel1683 and hel1632
  needs no CI path change. The prod-build list in D5(a) covers it.
