## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD: a4ee079af7b1ba15bfb0669c58ae760a756fe5c2 (commits 509d899db, a4ee079af). Diff base resolved live: 92412ad1e5dd9728a1872057297648c2255b5ebd.
Diff: e2e/support/hel514Sheets.ts (+25), e2e/hel514-google-sheets-connector-list.spec.ts (3 sites), e2e/hel514-google-sheets-return.spec.ts (1 site), and the change dir. No frontend/backend/schema change; useOAuthReturn.ts untouched.

### Phase 1: Spec Review — PASS
Issues: none blocking.

- AC1 "root cause found with a red reproduction": met, with a disclosed deviation the brief allows. Unmutated runs never went red locally (136/136 green, plus 33/33 under CPU load). The red evidence is the CI traces plus a local mutation red (6 failed, the same three tests as CI).
- I re-derived the root cause from the CI trace artifacts in lane scratch (ci/r1/tr) with the read-only parser, not from root-cause.md:
  - connector-list :20 desktop: click at 13.687. "Wait for load state" (the `waitForURL(/\/sources/)` no-op) at 13.816, followed at once by `expect("Google Sheets is connected.")` at 13.820 (5014 ms, failed). The `/home?googleSheets=connected` document only answered at 13.852, after the wait had already resolved on the old `/sources` URL. The app's first `/api/auth/me` came at 17.798 and the status GET at 18.312.
  - connector-list :59 desktop: the same shape. The wait came at 14.189, then alert expect at 14.203 (5029 ms, failed), the `/home` document at 14.245, and auth/me at 17.889.
  - return :23 desktop: worse than root-cause.md says. After the no-op wait, `expect(dialog).toBeVisible()` passed in 40 ms against the PRE-navigation dialog (16.295, before the `/home` document at 16.346). Then `toHaveValue(Spreadsheet)` timed out at 5002 ms. This is a third symptom of the same race and fits H1.
  - return :23 phone: the first iteration's wait (16.848) started after the `/home` document (16.829), so it really waited (dialog at 20.857). The second iteration's wait (44.793) started before the document (44.812), so it was a no-op and the dialog expect failed at 5001 ms.
  - H4: zero non-2xx/429 on the named routes in these traces. H1 is confirmed.
- AC2 (three consecutive green CI runs, desktop and phone) is Delivery task 5.1, which the orchestrator owns. It is correctly left unchecked and is not judged here.
- Tasks 1.x-4.x are marked done and match the diff. The N/A items (3.1-3.3, 4.3) carry their refutation reason.
- Every round-trip call site is covered: connector-list :44/:82/:141 and return :48. The exclusions are correct: form :34 has a real 503 and no navigation; return :117 waits for `accounts.google.com` on a static page that never returns.
- No scope creep. No API or schema impact. skip_specs is correct because the product is unchanged.
- CONSTRAINTS:
  - C1 is honoured. `ROUND_TRIP_BOUND_MS = 20_000` is explicit and derived from the measured trip (about 4x the slowest CI trip of ~5.1 s), it is stated in a comment and in root-cause.md, and it is not the 120/180 s test timeout.
  - C2 is a Delivery-phase rule and not yet applicable.

### Phase 2: Code Review — PASS
Issues: none blocking.

Gates (my own fresh runs, in WORKTREE_PATH):
- Every pre-commit hook step except root `lint` and `npm test` exits 0. The 34 steps are repo-integrity, typecheck, e2e-types, helio-mcp-types, format:check, schemas, spec-structure, openspec (+selftest), ci-complete-needs, dependabot (+selftest), cloud-run-cpu (+selftest), scala-quality, test-temp-dir-hygiene (+selftest), e2e-evidence-paths (+selftest), e2e-user-cleanup (+selftest, core selftest), e2e-guard-boot-wait (+selftest), prune-orphan-conversations selftest, no-credential-leak (+selftest), eslint-ts-rules (+selftest), api-url-guard (+selftest), tokens (+selftest) and e2e-shard selftest. Output is in lane scratch `eval1-hook.txt`.
- `npm test` was not run, because the diff cannot affect it. Root jest ignores `/e2e/` and `/openspec/` (jest.config.cjs testPathIgnorePatterns), and frontend jest has no changed input.
- Lint:
  - `eslint --max-warnings=0` on the three changed e2e files exits 0.
  - Full `eslint .` exits 1 with 34 errors in 9 files, all under `scripts/concertino/`. `git ls-files scripts/concertino` is empty, so these are gitignored rendered files: the CON-313 condition.
- The `--no-verify` on both commits is legitimate, and both commit messages disclose it with the reason (CON-185 satisfied). The executor ran only a subset of the other steps by hand; my full run above covers the rest.
- e2e: I ran all three hel514 spec files on the lane servers (lane DB helio_hel2233 via jdbc DATABASE_URL + DB_USER, which e2e/support/db.cjs accepts by stripping `jdbc:`). Settings were 2 workers and `--repeat-each=3`. Result: **51 passed (4.7m)**, 0 failed. Output is in lane scratch `eval1-e2e.txt`. The servers were stopped with stop-servers.sh and the ports are free.
- Every committed evidence file is byte-identical (`cmp`) to the runner-saved scratch file:
  - red-mutation-run.txt = red-mutation.txt
  - green-mutation-run.txt = green-mutation.txt
  - green-fixed-51.txt = green.txt
  - local-unmutated-136-green.txt = red1.txt
  - both ci-timeline-*.txt = tl-rep*.txt

Helper race review (`connectAndReturn`, e2e/support/hel514Sheets.ts:85-94):
- **Fast round trip vs the commit wait:** `waitForURL(/\?googleSheets=connected/, {waitUntil:"commit"})` is armed before the click, so a commit that lands during the click is still observed. A trip that is fast enough to commit `/home` and navigate on to `/sources` before Playwright checks is still caught: waitForURL listens for the committed navigation event and does not poll the current URL.
- **Premature resolution:** at arm time the page is on `/sources` with no `googleSheets` param. useOAuthReturn navigates to `record.returnPath`, which strips the param, and each theme iteration re-`goto`s `/sources`. The consent URL `...auth?state=stub` cannot match, so the wait cannot resolve on the old URL.
- **The `/sources` wait resolving too early:** it runs only after the `/home` commit, when the URL is `/home?googleSheets=connected`, so it must observe the client navigation.
- **Dialog matching the pre-navigation dialog:** this was a real defect in the old return :23 (see Phase 1). The new code cannot hit it, because the dialog assertion runs only after the new document committed and the URL is back on `/sources`.
- **A trip that never lands** (for example, a lost record goes to `/home` with no `/sources`) fails in 20 s with a clear wait error. Good.

CONTRIBUTING:
- File sizes: 121, 168 and 182 lines, all within budget.
- Comments carry their decision inline, with the ticket id only as a prefix.
- No dead code, no magic values: the bound is named and justified. Typed.

### Phase 3: UI Review — N/A
No trigger path changed (no frontend/**, ApiRoutes.scala, schemas/**, openspec/specs/**). The e2e behaviour was exercised in the Phase 2 run.

### Overall: PASS

### Change Requests
None.

### Non-blocking Suggestions
- e2e/support/hel514Sheets.ts:86-91: if `click()` throws, `landed` is left as an unobserved rejected promise. `await Promise.all([landed, click])` (or `landed.catch(() => {})` before the click) avoids an unhandled-rejection report on top of the real failure.
- e2e/support/hel514Sheets.ts:72-73 and root-cause.md "Fix and bound": the cited ranges are slightly off the traces.
  - Document-to-first-API gap: the comment says "3.9-4.4 s". Across the five traces I measured it is 3.64-4.21 s (13.852→17.798, 14.245→17.889, 16.829→20.592, 16.346→20.246, 44.812→49.021).
  - Click to status GET is about 4.6-5.1 s. The 20 s bound is unaffected either way.
- root-cause.md cites the 33-green run under CPU load (scratch red2.txt), but that run is not committed with the other evidence. Either commit it as .txt like the 136-green run, or drop the citation.
- root-cause.md could add the return :23 desktop signature found above: the dialog expect passed in 40 ms on the pre-navigation dialog. It is the clearest single proof of the old race.
