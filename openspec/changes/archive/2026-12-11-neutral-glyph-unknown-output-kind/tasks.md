## Standing Constraints

- [C1] Never read, print, grep, cat or source any .env file (including scripts/concertino/.concertino.env); no env-dumping commands; start servers only via start-servers.sh with DATABASE_URL for the lane DB (helio_hel2082) exported in the same command.
- [C2] Red first: commit the failing jest run as .txt evidence before implementation code; prove each guard with a mutation.
- [C3] Measure the neutral glyph's ink on the lucide-react version installed by `npm ci` in the worktree, never on the main checkout's node_modules.

## 1. Setup and reproduction

- [x] 1.1 `cd frontend && nice -n 19 npm ci` in the worktree; record the installed lucide-react version
- [x] 1.2 Confirm `SquareDashed` exists in that version; reproduce: a removed and an unknown-kind Output panel draw the chart glyph today (existing jest test asserts it)

## 2. Red test

- [x] 2.1 Rewrite the fallback test in `IconThumbnail.test.tsx` to assert removed (no `outputKind`) and unknown-kind blocks draw `SquareDashed` markup, differing from all seven kind glyphs and `ChartColumn`, with a live `chart` block still drawing `ChartColumn`
- [x] 2.2 Add the neutral glyph to the classification test's lists per the expected ink (design D2)
- [x] 2.3 Run the full `IconThumbnail.test.tsx` against unchanged source; commit the red output as `.txt` evidence in the change directory

## 3. Implementation

- [x] 3.1 Measure `SquareDashed`'s ink (HEL-2080 method); save the measurement as evidence; adjust `WIDE_X_GLYPHS`/`WIDE_Y_GLYPHS` and the test lists only if measurement says so
- [x] 3.2 Set `TYPE_ICONS.output` to `SquareDashed`; update the comments in `IconThumbnail.tsx` and `outputKindGlyphs.ts`
- [x] 3.3 Jest green; mutation (revert `TYPE_ICONS.output` to `ChartColumn`) turns the test red; record both

## 4. Running app

- [x] 4.1 Check `e2e/hel2048-home-output-kind-glyph.spec.ts` and `e2e/hel2080-home-glyph-fit.spec.ts` for assumptions that `data-glyph="output"` is the chart glyph; update if needed
- [x] 4.2 New fast Playwright spec: removed, unknown-kind (route-intercepted `outputKind`) and live chart Output panels at 390 and 1280 px, light and dark, asserting the neutral glyph differs from the chart glyph and is visible; screenshots saved as evidence
- [x] 4.3 Run the new spec and both existing Home glyph specs on the lane DB (2 Playwright workers)

## 5. Gates

- [x] 5.1 Lint, typecheck, format check, full frontend jest; no file created or grown past ~400 lines
