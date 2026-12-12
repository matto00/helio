## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD 386656ccfdd4949d7f7423cde6ac4783ef0af14d against base dda48edb45eaa17b9c99456122533da4f4ca1338 (resolve-review-base.sh, live; equals origin/main, so the branch is current with main).

### Phase 1: Spec Review — PASS
- AC1 (neutral glyph, distinct from the seven kind glyphs, legible in both themes): `TYPE_ICONS.output` is now `SquareDashed` (`IconThumbnail.tsx:30`). That entry is drawn only for an Output block with no known kind, because `iconBlocks.ts` reduces unknown values to `undefined` through `knownOutputKind`. The jest test checks the neutral glyph's markup against every `OUTPUT_KIND_GLYPHS` and `TYPE_ICONS` value, which goes further than the AC and covers the panel-type glyphs too. Legibility is shown in the screenshots below.
- AC2 (live Output panels keep their kind glyph): the jest test checks that a live `chart` block draws `ChartColumn` markup. The e2e spec checks `data-glyph="chart"` on the live board. The existing per-kind tests still pass.
- AC3 (tests for the removed and unknown-kind cases): covered in jest (no `outputKind`, and `"not-a-kind"`) and in e2e.
- Tasks 1.1–5.1 are all marked done and match the diff. Nothing is out of scope, and there is no backend, schema or CSS change. The spec delta validates with `openspec validate --strict`, and the new scenario matches what was built.
- Constraints: C1 was honoured (no .env access in the diff). C2: see the judgement on deviation (a) below. C3: lucide-react 1.86.0 is installed in the worktree; I confirmed it with `node -p`.

### Executor-reported deviations (verified)
- (a) The red run was not committed separately. This is accepted: the red evidence is committed alongside the implementation. I reproduced the red independently (see (e)). Note that `evidence/red-jest.txt` is a hand-written summary, not raw jest output (see suggestions).
- (b) SquareDashed's ink was derived analytically. Accepted. I read the installed `node_modules/lucide-react/dist/esm/icons/square-dashed.mjs` (1.86.0). Every path's centreline lies in x 3..21 and y 3..21: the corner arcs have radius 2, centred at (5,5), (19,5) and so on, and stay inside that box, and the dashes sit at 3 and 21. Growing by 1 unit per side for the stroke, as HEL-2080's method does, gives 2..22 on both axes. That is narrow, the same class as ChartColumn. getBBox of these primitives would return the same box, so the method difference does not change the result.
- (c) The removed case is emulated. Accepted. `PublicPanelListResolver.scala:118-155` gives a real removed panel `outputAccess: "removed"`, no `outputKind`, no `dataAsOf` and no `orphanedControlIds`. The emulation sets the first two. The glyph reads only `outputKind`, so the emulation matches the real removed panel for this feature. I confirmed in V94 (`panels.output_id ... ON DELETE CASCADE`) that deleting an Output deletes its panels.
- (d) The screenshots are in `<worktree>/e2e-evidence/HEL-2082/`, which is gitignored at `.gitignore:114`. That location is the repo's own spec-evidence convention: `e2e/support/evidencePath.ts` (HEL-1363) always resolves into the running worktree. It is not stray tool scratch, so it is not a C13 breach. It is lost at cleanup, so I persisted the files I cite (refs below). The directory also holds stale `neutral-glyph-*.png` files from an earlier version of the spec. They are harmless because the directory is gitignored.
- (e) No separate mutation was run. I ran the mutation myself in a throwaway detached worktree at HEAD, which has since been removed. With `TYPE_ICONS.output` reverted to `ChartColumn`, `IconThumbnail.test.tsx` gave 1 failed, 5 passed. The failing test was "draws the neutral glyph, not a chart..." (Expected SquareDashed path data, Received ChartColumn path data). The guard can be failed by the mutation.

### Phase 2: Code Review — PASS
I ran these gates myself in WORKTREE_PATH:
- `npm run lint`: exit 0
- `npm run format:check`: exit 0
- `npm run typecheck`: exit 0
- `npm --prefix frontend run build`: exit 0
- `npm test` with 3 workers: root 130/130 suites and 1339 tests passed; frontend 1171/1171 suites and 11952 tests passed.
- Playwright on the lane DB with 2 workers, ports 7514/10421: `hel2082-home-neutral-glyph` 4/4, `hel2048-home-output-kind-glyph` 4/4, `hel2080-home-glyph-fit` 4/4. All 12 passed.
- The backend's DB connections were all to `helio_hel2082`; `pg_stat_activity` showed no other helio* DB in use.

Code review:
- The change is a one-entry selection change with no new branch, as design D1 specified. The comments in `IconThumbnail.tsx` and `outputKindGlyphs.ts` are updated, and the unused `ChartColumn` import is removed.
- The tests are meaningful: they compare SVG markup, not just `data-glyph`, and the mutation turns them red. `SquareDashed` was added to the HEL-2080 classification list (NARROW), and the exact-set assertions still hold.
- File sizes: `IconThumbnail.tsx` is 101 lines, the test file 156 and the new e2e spec 127, all well under about 400.
- No dead code, TODOs or type escape hatches were added. The e2e spec's `ListedPanel` type is a local narrow view of the response, which is acceptable.

### Phase 3: UI Review — PASS
I did not use the shared Playwright MCP browser because its only page was on another lane's port (7509), and navigating it would have disrupted that lane. The running-app check instead uses my own Playwright run against this lane's servers on port 7514. Its fresh screenshots cover removed, unknown and chart boards at 1280 and 390 px in both themes, and I inspected them:
- The removed and unknown blocks draw a clear dashed square. It is legible on the light card (dark-grey dashes) and on the dark card (light-grey dashes) at both 1280 and 390 px. It is visibly different from the live chart block's bar-chart glyph.
- The removed and unknown screenshots are byte-identical for each width and theme (same sha256), as expected for a single neutral glyph. The chart screenshots differ from both.
- No console errors surfaced: the specs passed with the app's console-error guard behaviour unchanged.
- Persisted evidence:
  - /home/matt/Development/helio/.concertino/runs/HEL-2082/evidence/e2e-evidence/HEL-2082/removed-1280-dark.png
  - /home/matt/Development/helio/.concertino/runs/HEL-2082/evidence/e2e-evidence/HEL-2082/removed-1280-light.png
  - /home/matt/Development/helio/.concertino/runs/HEL-2082/evidence/e2e-evidence/HEL-2082/removed-390-dark.png
  - /home/matt/Development/helio/.concertino/runs/HEL-2082/evidence/e2e-evidence/HEL-2082/removed-390-light.png
  - /home/matt/Development/helio/.concertino/runs/HEL-2082/evidence/e2e-evidence/HEL-2082/unknown-1280-dark.png
  - /home/matt/Development/helio/.concertino/runs/HEL-2082/evidence/e2e-evidence/HEL-2082/chart-1280-dark.png
- These claims rest on checksums and image content, not on mtime ordering.
- Whether the glyph looks right is a subjective visual call, which I defer to the skeptic.

### Overall: PASS

### Change Requests
None.

### Non-blocking Suggestions
- `evidence/red-jest.txt` paraphrases the jest failure ("Expected: SquareDashed markup (...)") rather than recording the raw output. Future red evidence should be the raw runner output, so that it can verify itself.
- The stale `e2e-evidence/HEL-2082/neutral-glyph-*.png` files come from an earlier version of the spec. They are gitignored but could confuse whoever reads that directory.
- An unbound Output panel (no `outputId`) is a real, unemulated no-kind case. It could be added to the e2e spec cheaply if you want one case that uses no route rewrite.
