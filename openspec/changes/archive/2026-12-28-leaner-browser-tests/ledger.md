# Ledger: removed copies

CI seconds are the audit's medians (`work/med.json`). A blank access column means the copy checked no sign-in,
permission, security, billing or data-loss behaviour.

`removed-tests.json` names survivors for the removals the coming rules check can see. It cannot see tests registered
through a helper (the dialog scroll suite, the Home load matrix, the glass nav and sweep helpers) or cases that left a
loop inside a test or a loop over sizes and themes that stayed. For those, this ledger is the only record.

## Theme decisions (R1)

| File | Decision | Reason |
| ---- | -------- | ------ |
| modalScrollExtent (7 spec files) | one theme per size | scroll extent and content bottom only |

## One theme, first group (G1)

Read for colour, contrast, shadow and painted-pixel assertions; none found in the copies removed. `access` and
`data loss` rows keep one size in each theme (or, for `hel1028`, every size in light); the two bodies differ only in
the stored theme, so each kept test makes every assertion the removed copy made.

| File | Removed copy | CI s | Kept test | Access |
| ---- | ------------ | ---: | --------- | ------ |
| hel1023-...-invalid-states | the dark pass inside each of the 4 state tests | loop | same test, light pass | saved data (no layout write on load), kept in light |
| hel1028-layout-undo-redo-visual-revert | every `<vp> dark: drag, immediate undo, redo via <via>` | 55.1 | the same `<vp> light` title | data loss |
| hel1398-...-geometry | `scope ... (dark)` and every `containment ... (dark)` | 50.5 | the same title `(light)` | |
| hel1444-footnoted-chart-canvas-widths | `@1504px (dark)`, `@1900px (dark)` | 63.8 | the same width `(light)` | |
| hel1579-...-layout-and-accent | `820/900/1100px [dark]: the header keeps one row ...` | 20.0 | `[light]` (the accent audit keeps both themes) | |
| hel1579-...-selection-and-sweep | the dark pass inside `sweep 769-1100px` (title unchanged, still says "both themes") | loop | same test, light pass | |
| hel1668-header-meta | the dark pass inside all 8 tests | loop | same test, light pass | |
| hel1744-insight-panel-author-and-public-viewer | `(light phone)`, `(dark desktop)` | 53.1 | `(light desktop)`, `(dark phone)` | access |
| hel1746-ask-ui-viewer-free-and-errors | `(light phone)`, `(dark desktop)` | 47.4 | `(light desktop)`, `(dark phone)` | access |

## One theme, second group (G1)

Rule applied: a theme x size matrix (desktop and phone) keeps light at desktop and dark on the phone; any other matrix
keeps light. Every file was read for colour, contrast, shadow and pixel assertions; none is asserted in a copy removed.
`hel1584` records the dragged card's `boxShadow` but asserts nothing on it. CI s is the sum of the medians of the
removed titles; `loop` means the reduction is inside a test, so CI medians cannot show it.

| File | Removed copy | CI s | Kept test | Access |
| ---- | ------------ | ---: | --------- | ------ |
| hel1668-phone-sheet, items 1 (deep link), 2, 3 | the dark pass inside each, at 375, 390 and 768 | loop | same test, light pass (item 5 keeps both: compares colours) | |
| hel1668-schema-panel-copy, items 4 and 6 | the dark pass inside each | loop | same test, light pass (item 5 keeps both: asserts accent colours) | |
| hel1583 glass nav: tabs, icon position, menus | the 12 `dark theme` titles | 104.8 | the `light theme` title (the 6 contrast tests stay in both) | access (the free, beta and owner menu tests check what each tier can reach) |
| hel1583-mobile-dashboard, 7 layout tests | the `(dark)` describe | 55.7 | `(light)` (the 10 `measure` tests stay in both themes: chip contrast) | |
| hel1573 motion primitives | 4 `dark theme` titles | 108.3 | `light theme`, all four Motion modes | |
| hel1584 surface matrix | 4 `... / dark` | 74.0 | `... / light` | |
| hel2078-folder-header-pinned | 10 dark titles | 74.4 | the light titles | |
| hel2078-overview-widths | 5 dark widths | 73.3 | the light widths (the no-folders tests never had a theme loop) | |
| hel2078-desktop-unchanged | 8 dark titles | 69.9 | the light titles | |
| hel2107-folder-header-heights | `1280 px ..., dark`, `390 px ..., light`, light phone sheet | 58.3 | `1280 px ..., light`, `390 px ..., dark`, phone sheet dark | |
| hel1759-popover-keyboard-focus | desktop dark, phone light, the light hidden-trigger test | 66.9 | desktop light, phone dark, `phone dark: ... trigger is hidden` | |
| hel1646-skeleton-refresh-slot | 4 dark titles at 375 and 430 | 46.6 | the light titles | |
| hel2030-home-key-numbers-load | `375 light`, `1280 dark`, both cases | 47.9 | `375 dark`, `1280 light` | |
| hel1756 provenance popover | 3 titles (dark desktop two sizes, light phone) | 36.5 | desktop light two sizes, phone dark | |
| hel2042-proposal-review-summary | `390px, light`, `1280px, dark` for 4 kinds | 79.3 | `390px, dark`, `1280px, light` | |
| hel2043-patch-proposal-card | 390 light, 1280 dark, 4 cases | 119.3 | 390 dark, 1280 light | saved data (apply and reject), kept at both sizes |
| hel2043-dashboard-proposal-card | 390 light, 1280 dark, 3 cases | 85.1 | 390 dark, 1280 light | saved data (apply and reject), kept at both sizes |
| hel2010-source-warning-spacing | 2 `source detail panel` titles; the other theme inside the confirm-row and modal tests | 23.0 + loop | the other theme of the same size | data loss (the confirm-row test proves nothing is saved unconfirmed; it stays at both sizes) |
| hel1875-ai-disclosure | `light phone`, `dark desktop` | 37.6 | `light desktop`, `dark phone` | |
| hel514-google-sheets-return | one theme inside each round trip | loop | desktop light, phone dark | account connection, kept at both sizes |
| hel2097-move-picker-sheet | 3 dark `names the item` titles | 22.3 | the light titles | |
| hel2034 add-source suite | one theme inside all 3 tests, per size | loop | desktop light, phone dark | |

`hel1759`'s kept hidden-trigger test was found to pass before the dashboard had loaded, so a visible trigger could not
fail it (nor could its removed light twin). It now waits for the trigger to be rendered before asserting none is
visible. The title is unchanged.

## Dialog scroll (G3)

Each file's title `HEL-1774 modal scroll extent (<group>): <size>, <theme>` is removed for 375 light, 390 light,
390 dark and 1280 dark. Kept: 375x812 dark and 1280x800 light, with every dialog. All 22 dialogs stay. Where a row
reads 0.1 s the CI run skipped it (no dialog of the group is reachable at that width). The `settings` group has no
CI median in the audit data, so it has no row; its four copies are removed the same way. The popover tests are
unchanged (375 and 1280).

| Removed copy (group, size, theme) | CI s | Kept test | Access |
| --------------------------------- | ---: | --------- | ------ |
| dashboard-dialogs 375 light, 390 light, 390 dark | 0.3 | same group, 375 dark | |
| dashboard-dialogs 1280 dark | 22.1 | same group, 1280 light | |
| dashboard-panels 375 light, 390 light, 390 dark | 29.9 | same group, 375 dark | |
| dashboard-panels 1280 dark | 19.9 | same group, 1280 light | |
| shell 375 light, 390 light, 390 dark | 98.5 | same group, 375 dark | |
| shell 1280 dark | 35.4 | same group, 1280 light | |
| pipeline-palettes 375 light, 390 light, 390 dark | 49.6 | same group, 375 dark | |
| pipeline-palettes 1280 dark | 20.0 | same group, 1280 light | |
| pipeline-editor 375 light, 390 light, 390 dark | 47.1 | same group, 375 dark | |
| pipeline-editor 1280 dark | 16.5 | same group, 1280 light | |
| pipeline-dialogs 375 light, 390 light, 390 dark | 50.9 | same group, 375 dark | |
| pipeline-dialogs 1280 dark | 19.3 | same group, 1280 light | |

`pipeline-dialogs` holds the Share dialog. Only its geometry is measured here; no access check is involved.

## Faulty tests (G9)

- `output-history` was measured while showing "Loading history" in all 6 size and theme combinations
  (`proof-g9-before-fix.txt`).
- The same log showed two more cases with the same fault, which the plan did not name: `shape-picker` measured while
  showing "Loading shapes" (every 375 and 390 run, and 1280 light) and `pipeline-share` while its grants loaded (390).
  All three now wait for the loaded state.
- `mode.ts`: all 15 save tests swallowed a failed 5 s wait; each reopen took 6.4 to 7.5 s. The reopen now waits for
  the first row, the expected titles and the summaries (polled), and the `.catch` is gone. No assertion was removed.

## Background contrast (G2)

Every test here reads painted pixels, so both themes stay everywhere. CI seconds are the audit's medians.

| File | Removed copy | CI s | Kept test | Access |
| ---- | ------------ | ---: | --------- | ------ |
| hel2103-gradient-error-banner | all 12 `error banner contrast: <preset group>, <theme>, <width>px` titles (replaced, about 97 s estimated by the audit) | 346.2 | `every background kind, <theme>, 1280px` (default, worst gradient, grain, saturated colour, black image, white image) and `worst background, <theme>, 390px` (light: the worst gradient; dark: the saturated colour, which fails without the plate there) | |
| hel2103 cells | 8 gradient presets, paper texture, dark flat colour, `grid-colour-only` (asserted nothing) | (in the above) | the worst-case cell of each kind; the plate is one rule for all. `hel2120-text-contrast` still measures the presets on the same banner | |
| hel2083-image-tinted-rows | 8 `panel-list error plate: <image> image, <theme>, <width>px` | 78.5 | `hel2103` image-black and image-white cells: same element; it checks text, icon and Retry against the darkest and lightest band pixel, which includes every assertion of the removed test | |
| hel2083-image-tinted-rows | 4 `cross-filter indicator plate: ..., 390px` | 65.0 | the same image and theme at 1280px | |
| hel2029-backgrounds-render | 10 cases at 390px | 111.1 | all six cases at 1280px; at 390px `flat-twilight light` and `texture-grain dark` | |
| hel2029-backgrounds-scrolled | 4 cases at 390px | 56.8 | all at 1280px; at 390px `scrimmed-flat light` and `soft-gradient dark` | |
| hel2029-backgrounds-pinned | 4 `pinned body cell` cases at 390px | 47.5 | all at 1280px; at 390px `scrimmed-flat light` and `soft-gradient dark` | |
| hel2083-image-readability | `white image, light theme, 390px`, `black image, dark theme, 390px` | 32.5 | both images in both themes at 1280px; at 390px black light and white dark | |
| hel2083-image-plates | `share view empty state plate` white light 390px, black dark 390px | 15.4 | all four at 1280px; at 390px black light and white dark. Every `phone plates` test stays | public share view; contrast only, no access check |

## Home load and placeholder (G4, G5)

No colour is read by the load matrix, the measure, data-before-font, pinned-box or nav-guard tests, so they run light.
Matrix and `hel1749` tests are registered through loops or helpers.

| File | Removed copy | CI s | Kept test | Access |
| ---- | ------------ | ---: | --------- | ------ |
| hel1665 load matrix | 24 `Home load (605/606/608/610/612/613x900 <theme> <order>)` | 262.1 | the new `431x900 light` row and `620x900 light`, both orders | |
| hel1665 load matrix | every remaining `dark` row (both orders) | 203.7 | the same size and order, `light` | |
| hel1665 sentence measure, data-before-font, pinned boxes, nav guard | 8 `dark` copies | 77.4 | the same title, `light` | |
| hel1749 | all 44 titles (22 per theme: fragments at 10 widths, geometry at 7, one-line at 1280, reduced motion os and off, serif and mono) | 361.3 | 4 tests: `one painted bar fragment per line ... at every width` (light, 10 widths), `bars are 0.8em thick ... at every width and type style` (light: 7 widths, 1280 one bar, serif, mono), `light` and `dark reduced motion (os and off)` | |

The hel1749 shimmer and style assertions compare no theme colour, so they run light; the flat fill compares
`--app-surface-soft`, so it runs in both themes. The `lines-*.png` pictures it wrote are gone.

## Phone sweeps (G6)

| File | Removed or moved | CI s | Kept test | Access |
| ---- | ---------------- | ---: | --------- | ------ |
| hel1582-sweep-375-c8 | file removed: the 375 every-step-kind C8 sweep | 125 | the 390 C8 sweep (short names) and the 375 MAXIMAL sweep (long names) | |
| hel1582 MAXIMAL 375 | its dark pass on pull requests (still run with `HELIO_E2E_SLOW=1`, which no workflow does for 375) | about 136 (half of 273) | the light pass | |
| hel1582-sweep-768 C8 | moved to the weekly run, not removed | 100 | `e2e-slow.yml` runs the 768 file with the variable set | |

The audit noted the one difference: a control too narrow only with a short name at 375 would now be missed there.

## Screenshot-only tests (G7)

Each removed test's assertions were compared with its keeper first; none was found only in the removed test.

| File | Removed | CI s | Kept test | Access |
| ---- | ------- | ---: | --------- | ------ |
| hel2033-...-screenshots (file) | `handles idle, focused and mid-drag ...; phone has none` | 48 | `hel2033-...-handles` `390x844 keeps the stacked phone layout with no pane separators` | |
| hel2033-...-screenshots | `a 60-move drag keeps frames short` (printed timings, asserted only that the chart shows) | 28 | `hel2033-...-fit-and-chart` | |
| hel1632-...-step-and-screenshots | 8 `screenshots <width> <theme>` and 3 `screenshot motion <mode>` | 129 | `hel2033-...-handles` (opens the Output at 900px); for 375 and 430, `hel1705-live-output-refresh` `E: plain-chart LATEST tile and the compare overlay, desktop and phone` (opens the phone Preview tab); `hel1573` motion tests | |
| hel2035-resource-folders | 4 `evidence screenshots` | 55 | the same file's folder flows at 1280 and 390 | |
| hel2040-assistant-markdown | 4 `evidence: <theme> <width>px screenshot` | 44 | the same file's markdown tests | |
| hel1734-...-discard-keep-and-screenshots | 4 `... (screenshots)` | 41 | `hel1734-...-add-and-remove` | saved data; the keeper checks what is saved |
| hel1579-...-selection-and-sweep | 2 `evidence: the running page at 1440, 1280 and 820 wide` | 37 | the 1280 and 1440 tests and the 769-1100px sweep | |
| hel1656-...-screenshots | 2 `HEL-1656 screenshots at 430` | 23 | `hel1656-...-per-size-pull` | |
| hel2094 | `evidence: the Shared marker ...` dark 390, light 1280, dark 1280 | 40 | the grantee test (1280) and `... light 390px` | access |
| hel2077 | `evidence screenshots` dark 390, light 1280, dark 1280 | 30 | the grantee test (1280) and `evidence screenshots: light 390px` | access |
| hel2096 | `evidence: dark desktop side list and phone detail chip` | 11 | the grantee test and `evidence: light ...` | access |
| hel1579 sweep title | renamed: it no longer runs both themes | | | |

## Waits (G8) and the two flaky tests (G10)

| File | Removed | CI s | Kept test | Access |
| ---- | ------- | ---: | --------- | ------ |
| support/hel1575-dashboard-tabs | the wait for the 2 minute refresh timer in three changed-dot tests (a wait, not a check) | about 210 | same tests; the helper now asserts that its trigger sent the request | |
| hel1582 sheet-motion and MAXIMAL | the 6 s and 8 s pauses. Measured without them: busiest 60 s window 67 requests (limit 120), so no rate-window reset is needed | (in those tests) | same tests | |
| hel1582 sheet-motion (G1 part) | dark passes of Subtle and Off; dark pass of both `N fields` tests | loop | light passes, and one dark pass under Full for the backdrop colour (`--app-overlay` is per theme) | |
| hel516-palette-quick-create | `section order is identical across 5 independent fresh page loads` | 20 | `CommandPalette.test.tsx` `renders sections in the DECLARED order ...` (why the order was once unstable: `CreateCommandActions.test.tsx`); one real boot asserts the full order in `Add source opens in place from /pipelines` | |

The sheet-motion title changed, since it no longer runs both themes throughout.

`hel2269` six-stream test: under CPU throttling the streams opened 4.9 s (6x) and 7.9 s (12x) after the six cards were
on the page, so it now waits for the cards and then allows 15 s. It counts distinct pipelines, not responses.
