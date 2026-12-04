## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed: ticket.md, driver-brief.md, proposal.md, design.md, tasks.md against the live tree at HEAD
275e6a7b77a7c941b32b1e37cf9174d79012c670 (= base; nothing committed yet). The spawn-cwd guard printed READY.

### What I verified (with evidence)

- **The over-limit inventory holds, but the total is wrong.** `git ls-files frontend | xargs wc -l`, with
  json/snap/jpg filtered out, lists exactly the 12 in-scope files plus `frontend/index.html` (422). The per-file counts
  match design.md (461/689/714/548/690/962/472/422/658/685/649/615), and they are identical at 64a64faed (`git show`).
  **Their sum is 7,565, not 7,625.** The 7,625 figure appears in proposal.md:3 and design.md's Context, and the ticket
  inherits it from Linear.
- **Header/describe/mock figures for the 9 test files.** `grep -n -m1 '^describe('`, `grep -c '^describe('` and
  `grep -c '^jest\.mock('` reproduce every hdr/d/m triple in design.md exactly.
- **settingsSlice.ts structure.** `extractErrorMessage` :51, the types :58-149, `initialState` :150, 15
  `createAsyncThunk`s :202-388, `createSlice` :393, the exports :646-649. `extractErrorMessage` and `setAuth` are used
  only by thunks. There are no top-level side-effect calls. There is no import cycle: authSlice and sessionEpoch do not
  import settings. That leaves about 300 lines for the facade and about 200 for the thunks, so D2 is feasible.
  - There are 16 importers. All of them import from `settingsSlice`, and none from a sibling.
  - sessionResetGuard walks non-test files and treats `createSlice`/`createAsyncThunk` as library factories. It does
    not detect a multi-line `initialState = {`, so moving these declarations does not trip it.
  - `frontend/jest.config.cjs` sets no resetMocks, restoreMocks or clearMocks, as the design says.
- **Stylesheet reader inventory.** `grep -rn "HomePage\.css\|landing\.css"` across frontend/src, e2e and scripts finds
  every reader design D3 names: HomePage.css.test.ts:14, TimelineMark.nudge.test.tsx:38, DashboardChipRow.css.test.ts:73,
  landingFonts.css.test.ts:4, the hel1735 label, the comment in DashboardChipRow.css:59, and the importers HomePage.tsx:5
  and landing.ts:5. There are no others.
  - `reducedMotionScopeGuard.css.test.ts:18` excludes the `landing` directory by its full path, so parts kept in that
    folder stay excluded (the claim holds).
  - No theme guard or scripts list pins HomePage.css or landing.css by name.
  - featureHoverGating is a walk with `FILE_FLOOR`/`HOVER_RULE_FLOOR` thresholds, and splitting only raises the counts.
- **frontend/index.html stays out of scope (claim holds).** HEL-1947's description, read from Linear, scopes the epic to
  "every tracked file under `frontend/src/`". index.html is static marketing markup: inline script :43-57, landing.ts
  entry :77, sections :99-399. HTML has no import mechanism, so splitting it would need a build change.
  - The epic's fold-in ACs are already settled. HEL-1885, HEL-787 and HEL-795 are Done. HEL-1663, HEL-1673 and HEL-1695
    are Backlog, but each was already trimmed to its non-split remainder.
- **The PipelineDetailPage leak is real, and wider than the Context paragraph says.** These checks ran at base with
  `npx jest` in `frontend/`, nice 19:
  - Running `-t '^PipelineDetailPage Cancel confirmation'` alone gives 2 failed (it fails at `findByRole("button",
    {name: "Pipeline actions"})`).
  - Running all 53 PDP parts with `--randomize --seed=12345` gives 7 failed in 3 suites: cancelConfirmation (2),
    renameBeforeunload "rename step config" (4), and **metaBar "Share menu item" (1)**. metaBar is not in the 4 parts
    the design names (cancelConfirmation, renameBeforeunload, stepPreview, scheduleBar).
  - Running each metaBar describe alone gives:

    | Describe | Result |
    |---|---|
    | Share menu item | 1 failed |
    | pinned footer actions + header actions menu | 3 failed |
    | loading state | pass |
    | error state | pass |
    | dirty-state detection | 2 failed |

  - "pinned footer actions" has **no hook at all** (metaBar.test.tsx:171). It relies on the main describe's whole
    `beforeEach`, which sets every mock default (cancelConfirmation.test.tsx:65-96 has the same ~30-line shape).
  - `stubDialogMethods` matches pipelineMobileTestKit.tsx:66 as the design describes.
- **Line headroom of the PDP parts D5 will grow.** metaBar is **375** lines, renameBeforeunload 332, stepPreview 306,
  cancelConfirmation 251 and scheduleBar 205. The two largest parts, spine.test.tsx (398) and spine.lanesSources (390),
  have no headroom if they turn out to leak as well.
- **Describe-name prefix collision.** `PipelineDetailPage` is the name of the re-opened main describe (13 occurrences).
  It is a whitespace-delimited prefix of about 30 other top-level describe names, such as "PipelineDetailPage Cancel
  confirmation" and "PipelineDetailPage loading state". Jest matches `-t` against the full name, so
  `-t '^PipelineDetailPage '` selects every test in a part, and D5(ii)'s run-alone of the main describe measures nothing.
- **Prior-art lessons from the 3d archive skeptic reports were carried forward.** These are: reduced-motion twin
  grouping, R1 cited by read site, count thresholds on walks, and StrictMode (N/A here, since no component is split, and
  D6(e3) proves it with a diff check).

### Verdict: REFUTE

The plan is close. The method is sound and the measurements are otherwise accurate. But D5, the one place this change
adds code, has a missing decision that the measured tree makes likely to bite: a fix that grows a part past 400 lines.
D5 also has a run-alone proof that is vacuous for 13 of its describes.

### Change Requests

1. **D5 must state the line budget for the PDP parts it grows, and what happens when a part would pass 400.** The
   evidence is metaBar.test.tsx: 375 lines, with 3 describes that fail alone. One of them ("pinned footer actions + header
   actions menu", :171) has no hooks, so the verbatim-copy rule means pasting the main describe's `beforeAll` plus its
   ~60-line `beforeEach` (:63-130) into it. That pushes the file well past 400.
   - The driver brief's fix-in-PR rule ("a file this PR creates or grows past ~400 lines is split in this PR") then
     applies, but design Goals cover only "the 12 files" and "every NEW file", and D5 says nothing.
   - Decide, in design D5 and in tasks 2.1/2.2, one of the following:
     - (a) split such a part per D4/D4a, with the title multiset, parity and run-alone/random proofs re-applied to the
       resulting parts; or
     - (b) allow the copied setup to be extracted ONCE into a named helper under `features/pipelines/test/` and called
       from each describe. This departs from "verbatim", so say how the parity tool (D6b) treats it.
   - Add the PDP parts D5 touches to the Goals' at-or-under-400 statement and to the 6.5 line-count check.
   - Also correct the Context paragraph: it names only cancelConfirmation, renameBeforeunload, stepPreview and
     scheduleBar, but metaBar leaks too (see evidence). Say that the named list is illustrative and that (ii) is the
     authority.
2. **D5(ii)'s run-alone selection must be proven exact, not merely non-empty.** The main describe's name,
   `PipelineDetailPage`, is a prefix of about 30 sibling describe names, so `-t '^PipelineDetailPage '` runs the whole
   part. As written ("the run reports which tests ran so an empty match is a failure"), this would record the 13 main
   describes as "passes alone" without isolating them. Over-selection could also mask a leak if some other describe name
   is a prefix of a later one.
   - Require that, for each describe, the set of tests that actually ran (from `--json` `assertionResults` with status
     != pending) equals exactly that describe's tests.
   - Name the selection technique that achieves this, for example:
     - a `-t` alternation of the describe's exact full test names, each regex-escaped (names contain `(`, `)`, `?`,
       `+`); or
     - a negative lookahead that excludes the sibling names.
   - Record the selected-versus-expected comparison in `evidence/pdp-isolation-red.txt` and in the green proof.
3. **Fix the measured total.** proposal.md ("7,625 lines") and design.md Context ("7,625 ... identical to the HEL-1947
   inventory") state a sum the counts do not produce: 461+689+714+548+690+962+472+422+658+685+649+615 = **7,565**,
   identical at 64a64faed and 275e6a7b7. Correct both, and make the PR's before/after table use the re-measured value
   from task 1.2, not the inherited ticket figure. ticket.md mirrors Linear and can stay. Optionally note the discrepancy
   in the PR.

### Non-blocking notes

- D3 R1 for DashboardChipRow.css.test.ts: its `body()` helper already reads through `readCssWithImports`
  (DashboardChipRow.css.test.ts:4 and :58) at base, so there is no substitution, only the red proof. Say so
  ("already resolves imports; red proof only"), so the executor does not go looking for a `readFileSync` to change. The
  read site is :58; :73 is a call.
- D5(iii): jest's `--randomize` shuffles describes and tests WITHIN a file. That is the meaningful mode, because PDP
  parts share no state across files (each has its own jsdom), so file order alone proves nothing. State that the
  random-order proof is within-file `--randomize`.
  - At seed 12345, within-file randomization surfaced only describe-level leaks (above). If another seed surfaces a
    test-order dependence inside one describe, D5's "other leaks" rule routes it to triage. Make the escalation explicit,
    since that would leave (iii) unable to go green.
- D5 fixes only describes that FAIL alone. For the describes that pass alone, recording which leaked handles each one
  reads (`analyzePipelineMock`, `HTMLDialogElement.prototype.*`) would cheaply show that none passes alone through a
  different code path. This is optional.
- `features/home/test/` already exists (homeFixtures.ts, renderHome.tsx). D4's "never a pre-existing module" rule
  already covers this.
