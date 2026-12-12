## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD 386656ccfdd4949d7f7423cde6ac4783ef0af14d against base dda48edb45eaa17b9c99456122533da4f4ca1338. I resolved the base live with `resolve-review-base.sh` (exit 0), and it equals origin/main. The spawn-cwd guard returned READY.

### What I verified (with evidence)

**The diff.** It touches four code files: `IconThumbnail.tsx`, `IconThumbnail.test.tsx`, `outputKindGlyphs.ts` and the new `e2e/hel2082-home-neutral-glyph.spec.ts`. The rest are openspec artifacts. The behaviour change is one line, `TYPE_ICONS.output: ChartColumn -> SquareDashed` (IconThumbnail.tsx:30). The unused `ChartColumn` import is removed and the comments are updated. There is no backend, schema or CSS change.

**AC1: removed and unknown-kind panels draw a neutral glyph that is distinct and legible in both themes.**
- `iconBlocks.ts` `kindOf` sets `outputKind` only through `knownOutputKind`. A removed, unbound or unknown kind therefore becomes `undefined`, and that falls through to `TYPE_ICONS.output`, which is now `SquareDashed`.
- Distinctness is asserted in jest: the neutral markup is checked against every value of `OUTPUT_KIND_GLYPHS` and every other value of `TYPE_ICONS`, so it differs from all seven kind glyphs and all panel-type glyphs.
- Legibility: I re-ran the e2e spec myself and looked at the fresh screenshots. The servers ran on 7514/10421 against lane DB `helio_hel2082`; `pg_stat_activity` showed only `helio_hel2082` connections. The dashed square reads clearly at about 16 px at 1280 and 390 px, in light (dark-grey dashes on the beige card) and in dark (light-grey dashes on the dark card). It is plainly different from the bar-chart glyph. It uses the same stroke colour and size as its siblings because no CSS changed, so it sits in the same visual weight class as the kind glyphs.
- The removed and unknown screenshots have the same sha256 at each width and theme: 1280-light `5cdfa94a4e59`, 1280-dark `b797a2bf9c69`, 390-light `2292c32c9182`, 390-dark `b2ae3118c534`. That is the expected result for one neutral glyph, and it rests on content checksums, not on mtimes. I deleted the old PNGs before the run, so these are fresh captures.
- Persisted screenshots:
  - /home/matt/Development/helio/.concertino/runs/HEL-2082/evidence/e2e-evidence/HEL-2082/removed-1280-light.png
  - /home/matt/Development/helio/.concertino/runs/HEL-2082/evidence/e2e-evidence/HEL-2082/removed-1280-dark.png
  - /home/matt/Development/helio/.concertino/runs/HEL-2082/evidence/e2e-evidence/HEL-2082/removed-390-light.png
  - /home/matt/Development/helio/.concertino/runs/HEL-2082/evidence/e2e-evidence/HEL-2082/removed-390-dark.png
  - /home/matt/Development/helio/.concertino/runs/HEL-2082/evidence/e2e-evidence/HEL-2082/unknown-1280-light.png
  - /home/matt/Development/helio/.concertino/runs/HEL-2082/evidence/e2e-evidence/HEL-2082/unknown-390-dark.png
  - /home/matt/Development/helio/.concertino/runs/HEL-2082/evidence/e2e-evidence/HEL-2082/chart-1280-dark.png
  - /home/matt/Development/helio/.concertino/runs/HEL-2082/evidence/e2e-evidence/HEL-2082/chart-390-light.png

**AC2: live Output panels keep their kind glyph.** In jest, a live `chart` block draws `ChartColumn` markup. In e2e, the chart board's glyph has `data-glyph="chart"`. The HEL-2048 per-kind spec still passes 4/4 in my run.

**AC3: tests cover the removed and unknown-kind cases.**
- Jest, run fresh: `npm --prefix frontend test -- --testPathPatterns=IconThumbnail` gives 6 passed of 6.
- Mutation, run myself: I made a detached scratch worktree at HEAD under `.concertino/scratch/HEL-2082/`, reverted `TYPE_ICONS.output` to `ChartColumn`, and got 1 failed, 5 passed. The failing test is "draws the neutral glyph, not a chart, ...". The guard can therefore fail. I removed the scratch worktree afterwards, and `git worktree list` no longer shows it.
- E2E, run fresh with 2 workers and DEV_PORT=7514: hel2082 4/4 and hel2048 4/4, 8 passed.

**Lucide ink classification.** The installed `lucide-react` is 1.86.0 (`node -e require(...).version`). I read the path data in `node_modules/lucide-react/dist/esm/icons/square-dashed.mjs`. The corner arcs have radius 2 and are centred at (5,5), (19,5), (19,19) and (5,19), so they stay inside the centreline box 3..21. The dashes are at x or y = 3 and 21. With the 1-unit stroke growth, the ink spans 2..22 on both axes, which is narrow. It is correctly added to the test's `NARROW` list and is not in `WIDE_X_GLYPHS`/`WIDE_Y_GLYPHS`. The HEL-2080 exact-set classification test passes.

**Whether the e2e "removed" emulation is faithful.** I compared it against `PublicPanelListResolver.scala` (around lines 118-160). For a removed panel the server sends `type` output (unchanged), `config.outputId` (unchanged), `outputAccess: "removed"`, and no `outputKind`, `dataAsOf` or `orphanedControlIds`. The rewrite deletes `outputKind` and sets `outputAccess: "removed"`, but leaves `dataAsOf` and `orphanedControlIds` in place. The Home glyph path reads only `type` and `outputKind` (`iconBlocks.ts` `kindOf`), and `useShelfContent.ts:117` only skips removed panels for other content reads. The leftover fields therefore cannot affect the glyph, and the emulation is faithful for this feature. The spec's reason for emulating also holds: deleting an Output cascades to its panels, so a truly removed panel needs a second user's Output on the board.

**Gates on the changed files.** ESLint `--max-warnings=0` exit 0. Prettier `--check` exit 0. Line counts: 101, 156 and 127, all far below 400. The evaluator reported pasted exit codes for typecheck, build and the full jest suite. The full jest run is consistent with my targeted run, and nothing in the diff could change the typecheck outcome beyond what eslint and jest already exercised.

**Design judgement.** `SquareDashed` reads as an "empty slot": neutral, not an error and not a question. That is the right meaning for removed, unbound and unknown alike. It matches the stroke weight and colour of the sibling glyphs, so it does not jump out or look like a broken asset. The design's explanation for not reusing the grid's `CircleSlash`/`Lock` is sound, because the preview cannot tell the removal reasons apart and the same glyph must also cover a live panel with an unknown kind. Light and dark are at parity.

**Environment cleanup.** I stopped the servers with `stop-servers.sh` and confirmed no listener remained on 7514 or 10421. The e2e harness deleted its 8 throwaway users. I did not read any .env file.

### Verdict: CONFIRM

### Non-blocking notes
- `evidence/red-jest.txt` and `ink-square-dashed-lucide-1.86.0.txt` are paraphrased summaries, not raw runner output. My independent mutation run makes up for this here, but future red evidence should be the raw output.
- A real unbound Output panel (no `outputId`) is an un-emulated no-kind case that the e2e spec could add cheaply.
- The e2e spec only checks that the neutral markup differs from the chart's. Distinctness from the other six kinds is proven only in jest, which is enough.
