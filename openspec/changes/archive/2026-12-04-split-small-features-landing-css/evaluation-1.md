## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `afcefe13e8e5db2a5626411c19a0e711d7bca823` against the live-resolved base `275e6a7b77a7c941b32b1e37cf9174d79012c670`
(`resolve-review-base.sh`). All evaluator scratch is in the main checkout's `.concertino/scratch/HEL-1969/eval/`. The
worktree is clean at HEAD after review (`git status --short` empty). Servers were started and stopped through the
canonical scripts, and the throwaway base worktree was removed.

### Phase 1: Spec Review — PASS
- AC "every file at or under ~400": every file this diff touches is at or under 400. The largest is `PipelineDetailPage.metaBar.test.tsx` at exactly 400.
  My own close-out run of the D8 command returns only `frontend/index.html` (422), which is outside `frontend/src/` and
  matches `evidence/closeout.txt`.
- AC "public exports from current paths": `settingsSlice.ts` re-exports all 15 thunks, keeps `createSlice`, the 3
  action creators, `settingsReducer` and `export type { SettingsState }`. Zero importer edits. Typecheck is green.
- AC "same number of tests, titles kept": I ran the full frontend suite myself (11,350 tests). Its per-original
  multiset of titles and statuses equals the committed `jest-titles-base.txt` with 0 diffs, mapped through
  `split-map.txt`. A static `it(`/`test(` count of the base blobs agrees with the base inventory (an exact match for 7 of 9 files; the
  other 2 differ only by `.each`/multi-line forms).
- AC "PipelineDetailPage parts: per-describe setup, each passes alone and in random order, no production change":
  every hunk is an insertion (no deleted lines) of the main describe's `beforeAll(stubDialogMethods)` and/or its
  `analyzePipelineMock` default, placed as the first hooks of the describe. I ran 83 top-level describes alone across
  every `PipelineDetailPage*.test.tsx` part with exact-name selection (selected == expected): 83/83 green. I also ran the
  5 touched parts alone with no seed and with `--randomize --seed=7` and `--seed=1234`: all green.
- C3 (base evidence before edits): commit `a0615ace7` (base evidence + D5 red) precedes every source or test commit.
- C5: `git diff --name-only` shows no production `.tsx` change. The only non-test, non-CSS production files changed
  are the three `settings/state` modules.
- The file-length cleanup epic's id does not appear in any added line or commit message (checked by grep).
- Scope: nothing outside the 12 files, the 3 R1 readers and the 5 PDP parts.

### Phase 2: Code Review — PASS
Gates, run fresh in `WORKTREE_PATH`:
- `npm run lint`: rc 0, zero warnings
- `npm run format:check`: clean
- `npm run typecheck`: rc 0
- root `jest`: 127 suites, 1,286 tests passed
- frontend jest (`--shard 1/2` + `2/2`, 3 workers): 1,094 suites, 11,350 tests passed
- `npm --prefix frontend run build`: rc 0
- `check-landing-build`, `check-tokens`, `check:repo-integrity`, `check:openspec`, `check:spec-structure`,
  `check:e2e-types`, `check:eslint-ts-rules`: all OK

Executor claims, checked independently:
- **CSS split is verbatim.** I diffed the base blobs (`git show 275e6a7b7:...`) against the concatenation of the parts
  in `@import` order. HomePage differs only by 2 deleted blank lines (base lines 337 and 623, the ends of the parts).
  landing differs only by 1 (base line 385). The entries hold one header comment plus `@import`s and no rules. The
  `sed -n` ranges in `css-generator-commands.txt` match the cut points.
- **Built CSS identity.** I built base in a throwaway `git worktree add --detach` (fresh `npm ci`, removed afterwards)
  and head in the lane worktree, then compared sha256 of every non-JS dist file: 33 of 34 are identical. That covers
  every CSS asset (same hashed names), `index.html` (the landing page) and all static assets. The one difference is
  `app.html`, and only in the `app-*.js` script hash. That is expected from the `settingsSlice` module split; its source
  is proven verbatim below.
- **settingsSlice split is verbatim.** Line-range diffs against the base blob:
  - thunks: base 202-391 equals `settingsThunks.ts` 58-247.
  - `extractErrorMessage`: base 47-56 equals `settingsThunks.ts` 47-56.
  - `createSlice` through the exports: base 393-649 equals `settingsSlice.ts` 43-299.
  - state types plus `initialState`: base 58-200 equals `settingsSliceState.ts` 6-148. The only change is an added `export` on 8 declarations.
- **Test split parity.** I compared the trimmed line multiset of each base original against the union of its parts and
  helpers. Every base line missing at head is a declaration that gained `export` in a helper, or a `jest.mock` factory
  shell. Every extra head line is an import, an `export`, a one-line delegating `jest.mock`, a re-opened describe
  header, or a per-part copy of a top-level hook or `jest.mocked` handle. The single semantic-looking extra is
  `withSource`, which Prettier re-wrapped with a trailing comma after `export` was added (the same value), as the
  executor said.
- **Mocks and hooks per part.** Every part keeps exactly the set of `jest.mock` paths of its original. No helper
  contains `describe`/`it`/`test`/hooks, and `jest --listTests` lists no helper. No `eslint-disable`, `@ts-ignore`,
  `any`, `TODO` or `FIXME` was added.
- **R1 readers.** `HomePage.css.test.ts:14`, `TimelineMark.nudge.test.tsx:37` and `landingFonts.css.test.ts:6` now read
  through `readCssWithImports`. A repo-wide grep finds no other path reader of either stylesheet. The
  `DashboardChipRow.css.test.ts` `body()` helper already read through `readCssWithImports` at base.
- **D4 leakage check run at head instead of base.** I accept this as equivalent evidence. Each part repeats the
  original's file-level header and holds its describes verbatim, so a describe that passes alone at head would also
  pass alone at base.

### Phase 3: UI Review — PASS
- Servers: started with `start-servers.sh` on 7401/10308 with the lane DB (`helio_hel1969`, JDBC form) exported in the
  same command. `assert-phase.sh servers` printed PASS. Stopped with `stop-servers.sh` ("STOPPED ports=7401,10308").
- e2e, Playwright 2 workers, lane DB exported in the same command: 8 specs, 105 tests, **105 passed**. The specs were
  `hel1578-home-page`, `hel1562-landing-page`, `hel1583-home-375`, `hel1749-home-opening-skeleton-lines`,
  `hel1642-home-phone-timeline`, `hel503-palette-global-resource-search`, `hel519-recent-navigation` and
  `hel1757-web-fonts-local`. `hel1578-home-page` includes the test that failed once in the executor's batch ("a seeded
  user: one summary request ... Retry posts one run"), and it passed here. Throwaway users were removed by the spec
  cleanup ("deleted 76 recorded throwaway user(s)").
- Shared MCP browser: it was on `about:blank` (no dialog) before I navigated to my port 7401.
  - Landing page at 1280: renders, the sticky header applies, and a rule from the moved part `landing.build.css`
    applies (`.center` padding-top 128px, max-width 900px).
  - At 390x844 there is no horizontal overflow, and the console has 0 errors.
  - Afterwards I left the browser on `about:blank`.
- Ask panel and populated patch-set review were not captured. I judge this gap non-material: no production `.tsx` changed, the stylesheets those
  screens use are untouched, and every emitted CSS asset is byte-identical. The home and palette PNG noise is
  explained by the executor's head-vs-head control run.

### Overall: PASS

### Change Requests
(none)

### Non-blocking Suggestions
- `tasks.md` 6.5 is ticked but cites `evidence/pr-table.txt`, which does not exist. The design also names
  `evidence/css-build-compare.txt`, `evidence/allowed-diffs.txt` and `evidence/mock-delegation-probe.txt`, and none of
  them exists. Their content is in `line-counts-before/after.txt`, `css-proof.txt`, `settings-slice-proof.txt` and
  `pin-red-mock-delegation.txt`. At Delivery, either build the PR before/after table from the line-count files or fix
  the task text, so the artifacts match the checklist.
- The D3 parser-parity red on a scratch "imports followed by a rule" entry was not built. The byte-level concatenation
  diff and the built-CSS identity are stronger proof of the same property, so this is not blocking. Name the omission
  in the PR.
- `e2e/support/hel1735-feature-hover.ts:55`: the label `features/home/ui/HomePage.css a.home-card:hover` now points at
  a rule that lives in `HomePage.cards.css`. Design R3 says to leave labels unchanged, which is acceptable, but 3d
  repointed a similar label (`DashboardList.rows.css`). Consider the same for consistency.
