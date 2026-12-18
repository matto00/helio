## Skeptic Report — final gate (round 2, skeptic-final-2.md)

Reviewed HEAD `f0574682d60096c99832e4a2c4a2de642de88bfe`.

- The spawn-cwd guard printed `READY ambient=/home/matt/Development/helio branch=feature/modular-connector-pattern-tiles/hel-2181`.
- I read the binding `constraints.txt` and the driver brief `p2181.txt` in full before starting.
- `resolve-review-base.sh` resolved the base live (exit 0) to `cad3fc26e91f2ab10de97668e14259095c016872`. That is the PR's parent, so origin/main has not moved. The diff is 92 files.

### What I verified (with evidence)

**Delta since round 1 (`de2aeeadd..HEAD`).**
- `git diff --stat de2aeeadd HEAD` shows exactly 2 files:
  - `AddSourceModal.brands.test.tsx` (+22)
  - `evidence/red-brand-kind-vs-id-jest.txt` (+602)
- No production file changed. Everything round 1 verified about the production code, including the backend, the read paths and the stored rows, is still the same bytes. I took round 1's findings as claims. I re-checked the parts that bear on the verdict, listed below.

**CR1 (round 1): closed, reproduced by me.**
- The new test mocks the 7 fallback brands plus `{id: "acme_api", kind: "rest_api", ...}`. It selects "Acme API", then CSV, then "Acme API" again, and asserts that "Endpoint path" (the REST form) is shown.
- Green on the lane worktree: 5/5 passed, exit 0. Ref: `/home/matt/Development/helio/.concertino/runs/HEL-2181/evidence/.concertino/scratch/HEL-2181/skeptic2-green-brands.txt`
- I applied CR1's own mutation in a detached scratch worktree at HEAD: `AddSourceModal.tsx:54` becomes `const sourceType = brandId as SourceType; void brands;`.
  - Result across the AddSourceModal and SourceBrandPicker suites: 1 failed, 40 passed, exit 1.
  - The failure is the new test, with `Unable to find a label with the text of: Endpoint path`.
  - Before this round, the same mutation gave 40/40 passing. So the test can fail, and it fails for the right reason.
  - The diff and the verbatim output are in `/home/matt/Development/helio/.concertino/runs/HEL-2181/evidence/.concertino/scratch/HEL-2181/skeptic2-mutation-a.txt`.
- The committed red run, `evidence/red-brand-kind-vs-id-jest.txt`, is raw jest output: the npm banner, the act warnings, `● ... shows the form of the selected brand's kind, not of its id`, and 1 failed, 4 passed. It matches my reproduction.
- Hygiene on the changed file: eslint `--max-warnings=0` exit 0, prettier `--check` exit 0, frontend `npm run typecheck` exit 0.

**A residual mutant survives (non-blocking, see notes).**
- Mutant: `brands.find((b) => b.kind === brandId)?.kind ?? "rest_api"`, which looks the brand up by kind instead of id. It passes all 41 tests, exit 0.
- Why it survives: the test brand's kind, `rest_api`, equals the fallback default. A lookup that misses still lands on the REST form.
- Diff and output: `/home/matt/Development/helio/.concertino/runs/HEL-2181/evidence/.concertino/scratch/HEL-2181/skeptic2-mutation-b.txt`.
- So the test proves "the id is not used as the kind". It does not prove "the brand's kind is used" for a kind other than the default.
- I am not refuting on this, for three reasons:
  - The production line is correct. I read it at `AddSourceModal.tsx:54`.
  - CR1's literal request, including the `rest_api` example that round 1 itself prescribed, is met.
  - The surviving mutant is a test-strength gap, not a behaviour defect. Today it affects only brands that don't exist yet. This is the last round in budget.

**AC trace (re-checked against ground truth).**
- **AC1.** I read `backend/src/main/scala/com/helio/domain/connectors/README.md`.
  - It has these sections: "The layers, as code", "Where auth lives", "Two read paths", "Format and flattening", "Sync marker", "How to add a connector" (three cases: brand only, new kind, new transport), "Brand-aware create sites (not built yet)", and "Worked example: Google Sheets".
  - Each step names the exact file to touch, including the fixture/fallback pair that tests pin together, and the `ConnectorAuthShape.encode` warning about `config.brand`.
  - Judgment: a later ticket can follow it as a real how-to. **Met.**
- **AC2, AC4, AC5, AC6, AC8.** No production change since round 1. Round 1 recorded fresh sbt, helio-mcp and frontend runs on these same bytes, and I re-checked the spec delta text against the code line it governs. I add nothing new here. **Met.**
- **AC3.** Re-judged visually; details below. **Met.**
- **AC7.** README worked example verified as above. Nothing for Sheets, BigQuery, Snowflake, S3 or GCS is in the diff. **Met.**

**UI and design judgment (fresh, my own captures).**
- Setup:
  - Servers: started with `start-servers.sh` on 7613/10520, with `DATABASE_URL` pointing at the lane DB `helio_hel2181` and exported in the same command. `assert-phase.sh servers` gave `PASS servers`.
  - Browser: I used my own headless Chromium, not the shared MCP browser.
  - Output: `/home/matt/Development/helio/.concertino/runs/HEL-2181/evidence/.concertino/scratch/HEL-2181/skeptic2-shots.txt`.
- Screenshots (all persisted):
  - 1280 light, REST selected: `/home/matt/Development/helio/.concertino/runs/HEL-2181/evidence/.concertino/scratch/HEL-2181/skeptic2-shots/1280-light-rest.png`
  - 1280 dark, SQL reached with arrow keys and focused: `.../skeptic2-shots/1280-dark-sql-focus.png`
  - 390 light: `.../skeptic2-shots/390-light-rest.png`
  - 390 dark, SQL focused: `.../skeptic2-shots/390-dark-sql-focus.png`
  - Sibling, Settings > Appearance in dark: `.../skeptic2-shots/1280-dark-settings-canvas-sibling.png`
- What I judged:
  - The tiles read as the same family as the Type style and Canvas cards: hairline border, large radius, an accent border with a dim accent wash when selected, and a visible focus ring in dark mode.
  - Icons are plain line icons for every generic kind, as the ticket requires. No third-party logo ships.
  - Spacing between the picker, the "Source name" label and the form follows the modal's existing field rhythm.
  - Light and dark are at parity.
- What I measured:
  - 1280: 7 tiles at 119x72 (rows of 4 and 3).
  - 390: 151x72 in 2 columns.
  - Document and dialog horizontal overflow is 0 in all four captures.
  - 0 console errors.
  - Initial focus is the dialog title (H2).
  - The connector requests were `/api/connector-brands` and `/api/connectors`, with no `/api/connector-types`, as the spec delta requires.
- Picker-first order, judged by my eye: the source type comes before the name. That is the natural order (choose what, then name it), and it matches the screenshots. **Accepted.**

**Cleanup.**
- Throwaway user `a709e22e-87f2-434a-adf4-eeb318eb899a` was deleted from `helio_hel2181` with `buildUserDeleteSql`, by exact id and email. A check afterwards found 0 rows.
- Servers were stopped with `stop-servers.sh` (`STOPPED ports=7613,10520`).
- The scratch mutation worktree was removed with `git worktree remove`. `git worktree list` shows 0 `skeptic2` entries.

### Verdict: CONFIRM

### Non-blocking notes
- **Hardening the brand-kind test (optional, one line).** In the new test, give the extra brand a kind other than the fallback. For example, `{id: "acme_db", displayName: "Acme DB", kind: "sql_database", transport: "sql", ...}`, then assert the `group` "Database dialect" is shown. That kills the surviving mutant in `skeptic2-mutation-b.txt`. The README's next brands (BigQuery, Snowflake) are exactly the case where id and kind differ and the kind is not `rest_api`, so this is worth folding into the first brand ticket if not done here.
- Carried from round 1 and still present:
  - The `connector-registry` spec delta's MODIFIED requirement is still titled "SourceTypeToggle renders from the registry", which names a deleted component. A RENAMED entry would fix that.
  - At 390px, the 7-tile picker pushes the name field to about y=480. Fine today. Consider a compact phone variant when branded tiles grow the list.
