# Planted faults

Each fault was planted in product source, seen red, and reverted (`git status --short frontend/src` clean after).
Saved outputs are under `.concertino/runs/HEL-2299/evidence/` in the main checkout.

| Group | File | Edit | Went red | First error line | Output |
| ----- | ---- | ---- | -------- | ---------------- | ------ |
| G3 and G9 dialog scroll | `shared/ui/Modal.css` | `.ui-modal__body` `position: relative` to `static` | 13 of 15 `modal scroll extent` tests, both kept cells, all 7 groups (the other 2 passed, 1 skipped); includes the three dialogs fixed in G9 | `output-history 375x812 dark injected: dialog scrollHeight 2221 vs content bottom 729.796875` | `fault-modal-position.txt` |
| G11 stylesheet guard | `app/App.shell.css` | `padding: 3px` added to the dark `.app-command-bar__logo:focus-visible` rule | `themeSizeParity` "no theme rule in frontend/src sets anything but paint" | `app/App.shell.css \| :root[data-theme="dark"] .app-command-bar__logo:focus-visible \| padding: 3px` | `fault-guard-padding.txt` |
| G1 hel1023 | `dashboards/state/dashboardLayout.ts` | `resolveFor` returns the saved layout without deriving | 4 of the state tests (A_lg_only, B_partial, C_lg_coords_everywhere, D_md_overlap), light | `A_lg_only light @1500 (md) reading order` | `fault-g1a-A.txt` |
| G1 hel1028 | `layout/state/layoutHistoryThunks.ts` | undo and redo re-apply the current layout | all 8 kept drag and resize tests | `Expect "poll toBe"` failed | `fault-g1a-A.txt` |
| G1 hel1398 scope | `panels/ui/PanelContent.compact.css` | title clamp no longer limited to footnote cards | `scope ... (light)` | `Quarterly revenue table: title is not line-clamped` | `fault-g1a-A.txt` |
| G1 hel1398 containment, hel1444 | `panels/ui/PanelContent.layout.css` | footnotes get `min-height: 90px` | all 4 kept containment tests, both `hel1444` widths | `note ends inside the content box`; `bar-none-w2 @1504 light: note0 ends inside content` | `fault-g1a-A.txt` |
| G1 hel1668-header-meta | `pipelines/ui/spine/PipelineSpineHeader.layout.css` | `.spine-header__meta-text` `contain: none`, `flex-wrap: nowrap` | 5 `never shows a cut figure` tests, `hidden count reserves no width (1280x800)` | `the relative time is fully visible`; `the pipeline name is not truncated` | `fault-g1a-A.txt` |
| G1 hel1744 | `panels/insight/InsightPanelBody.tsx` | only the first citation is passed to the renderer | both kept tests (light desktop, dark phone) | `toHaveCount` failed (two chips) | `fault-g1a-A.txt` |
| G1 hel1746 (access) | `ask/ui/AskAnswerCard.tsx` | the pin button ignores `pin === null` | both kept tests | `toHaveCount` failed (a viewer sees a pin) | `fault-g1a-A.txt` |
| G1 hel1746 (access), free user | `ask/ui/AskUpsell.tsx` | upsell text changed | both kept tests | `toBeVisible` failed (the upsell) | `eval1-faults-a.txt` (evaluator) |
| G1 hel1579 header and sweep | `pipelines/ui/spine/PipelineSpineHeader.layout.css` | `.spine-header__name` `min-width: 700px` | `820/900/1100px [light]`, `sweep 769-1100px` | `"spine-header__name" (right 1100) overlaps "ui-status-chip"` | `fault-g1a-B.txt` |

No product fault was planted for the `mode.ts` reopen: it removes a wait, not a check. Its proof is the timing log.

## Background contrast (G2)

All edits in `app/App.dashboardCanvas.css`.

| Group | Edit | Went red | Output |
| ----- | ---- | -------- | ------ |
| G2 hel2103 | error banner loses the opaque `var(--app-bg)` layer | `every background kind` light and dark 1280px; the `image-white` text, icon and Retry lines fail by name | `fault-g2.txt` |
| G2 hel2103, phone | the same edit, only the 390px tests run | `worst background, light, 390px`: `worst-black-to-white text vs darkest pixel`; `worst background, dark, 390px`: `color-saturated text vs darkest pixel` | `r4-banner-plate.txt` |
| G2 cross-filter | cross-filter plate loses `var(--app-bg)` | `cross-filter indicator plate` black light and white dark, 1280px (the other two images and theme pairs pass without the plate) | `fault-g2.txt` |
| G2 render, readability | scrim 82% to 30% | `flat-twilight light` at 1280px and 390px, `flat-paper dark 1280px`; `hel2083-image-readability` at both widths | `fault-g2.txt` |
| G2 empty and chip plate | `background: var(--app-bg)` to `transparent` | `share view empty state plate` at 1280px and at 390px (black light, white dark), `pinned cell band and phone plates` | `fault-g2.txt` |
| G2 scrolled | appended rule making `td.ui-data-grid__pinned-cell` transparent | `scrolled rows are not legible` at 1280px and both kept 390px cases | `fault-g2.txt` |
| G2 pinned | the same rule with `background: #ff00ff` | `pinned body cell` at 1280px and both kept 390px cases, plus the user-colour and edit-mode tests (a transparent cell alone leaves this file green, correctly) | `fault-g2b.txt` |
| G2 one image per cell | test edit, not product: both image cells given the black upload | `every background kind` light and dark: `the white image paints a lighter canvas than the black one` | `fault-g2b.txt` |

## Home load and placeholder (G4, G5)

| Group | File | Edit | Went red | Output |
| ----- | ---- | ---- | -------- | ------ |
| G4 605px rule | `home/ui/HomePage.opening.css` | inside the 605px media rule: `white-space: normal; max-width: 12em` | the matrix at 620, 1024, 1280 and 1440 (both orders), mono and serif 1280, both `hel1749` geometry tests. 431 stays green, as it should | `fault-g45-605.txt` |
| G4 matrix below 605, G5 fragments | the same file, alone | placeholder `max-width: 12em` | the matrix rows below 605px (`runs card top`), 431x900 among them; `one painted bar fragment per line` (`one line at 431px`). Rows from 620 up stay green: the 605px fault above covers them | `r4-placeholder.txt` |
| G4 sentence measure, data-before-font | the same file, alone | sentence `max-width: 10em` | the three `long opening sentence` tests and the three data-before-font widths, each on its line count | `r4-sentence.txt` |
| G4 pinned boxes and nav guard | the same file, alone | `.home-opening { margin-bottom: 200px }` | `boxes equal the pinned base numbers` (`shelfHead.top`), `375x667 ... above the bottom nav` (`runs heading bottom above the nav`) | `r4-margin.txt` |
| G5 geometry | the same file, alone | bar `mask-image: none` | `bars are 0.8em thick ...`: `one painted bar per fragment per column, got [[],[],[],[],[]]` | `r4-mask.txt` |
| G5 flat fill (os) | `shared/ui/Skeleton.css` | both flat fills `--app-surface-raised` | `light` and `dark reduced motion`, at the `OS reduced motion` step | `fault-g45-b.txt` |
| G5 flat fill (app off) | `shared/ui/Skeleton.css` | only the `data-motion="off"` fill changed | `light` and `dark reduced motion`, at the `app motion off` step | `fault-g5-off.txt` |

A first try at the 605px fault (`max-width` alone) left the Sans rows green, because the rule forces `nowrap`.

## Phone sweeps (G6)

| Group | File | Edit | Went red | Output |
| ----- | ---- | ---- | -------- | ------ |
| G6 | `pipelines/ui/mobile/PipelineMobile.layout.css` | sheet buttons, inputs and selects 22px high, their hit expanders removed | `AC4 (C8)` 390x844 and `MAXIMAL sweep` 375x812: `"Step actions for Filter rows" x: bisected x-axis hit extent must clear ...` | `fault-g6.txt` |

## Screenshot-only tests (G7): faults seen by the keepers

One patch of small product faults, applied with `git apply` and reverted (`g7-faults.patch` in the lane scratch). The
run made with it (`fault-g7.txt`) was cut off and holds no error text, so the rows below cite the evaluator's run of
the same patch (`eval1-faults-g7.txt`), its single-subject faults (`eval1-faults-a.txt`), or a later run.

| Keeper for | Edit | Went red, with the first error | Output |
| ---------- | ---- | ------------------------------ | ------ |
| hel2033 screenshots | a `role="separator"` in `MobilePipelineHeader.tsx`; live-output canvas and toggle hidden by CSS | handles `390x844 ... no pane separators` (`toHaveCount`), `double-click resets a pane` at 900px (`toBeGreaterThan`); fit-and-chart `the chart is wider and taller mid-drag` (`toBeVisible`) | `eval1-faults-g7.txt` |
| hel1632 screenshots | `appearancePrefs.ts` forces `data-motion="full"`; the toggle fault above | `HEL-1573 primitives under Motion = off` (`moving animations longer than 0.01ms`); the 900px handle test above | `fault-g7-motion.txt`, `eval1-faults-g7.txt` |
| hel2035 evidence | folder row groups named `Group <name>` | the two phone folder flows (`toBeVisible`) | `eval1-faults-g7.txt` |
| hel2040 evidence | markdown wrapper class renamed | `renders the markdown element set` (`toHaveText`) | `eval1-faults-g7.txt` |
| hel1734 screenshots | `data-draft-root` never set | add-and-remove, desktop light (`toHaveCount`); phone dark, the edit alone (`toHaveCount` of draft cards) | `eval1-faults-g7.txt`, `r4-single.txt` |
| hel1579 evidence | `.pipeline-detail-page` `min-height: 2000px` | `1280x800: ... without page scroll` (`toBeLessThanOrEqual`) | `eval1-faults-g7.txt` |
| hel1656 screenshots | the indicator never says `ready` | `a pull past the threshold refreshes ...` at 375 and 390 (`toHaveAttribute`) | `eval1-faults-g7.txt` |
| hel2094 evidence (access) | the palette says `Lent` for `Shared`, alone | the grantee test and `evidence: ... light 390px`, both at the palette row (`toBeVisible`). The owner-row test stays green | `eval1-faults-a.txt` |
| hel2077 evidence (access) | the list says `(Lent)` | the grantee test (`toBeVisible`) | `eval1-faults-g7.txt` |
| hel2077 phone case (access) | the phone sheet marker says `Lent` | `evidence screenshots: light 390px`, at the sheet marker (`toBeVisible`) | `eval1-faults-a.txt` |
| hel2096 evidence (access) | the side list says `then` for `next` | the grantee test (`toBeVisible`) | `fault-g7b.txt` |
| hel2096 phone case (access) | the phone schedule chip is editable for a grantee | `evidence: light ...` at the chip (`button`, not `span`) | `eval1-faults-a.txt` |

## Waits (G8) and flaky tests (G10)

| Group | File | Edit | Went red | Output |
| ----- | ---- | ---- | -------- | ------ |
| G8 changed dot | `dashboards/tabs/tabsBrowserTriggers.ts` | the visibility listener is not registered | all three slow dot tests, in 10 s: `page.waitForResponse: Timeout 10000ms exceeded` | `fault-g8-g10.txt` |
| G10 hel516, browser | `commandPalette/model/builtInActions.ts` | Navigation and General swapped in `SECTION_DISPLAY_ORDER` | `Add source opens in place from /pipelines` (`toHaveText`) | `fault-g8-g10.txt` |
| G10 hel516, jest | the same edit | | `renders sections in the DECLARED order` | `fault-g10-516-jest-reorder.txt` |
| G10 hel516, jest | `commandPalette/ui/CommandPalette.tsx` | the section sort is not applied | the same jest test | `fault-g10-516-jest-nosort.txt` |
| G10 hel2269 | `panels/services/pipelineRunFanout.ts` | `REOPEN_DELAY_MS` 500 to 0 (HEL-2269's own recorded fault) | the six-stream test, 3 of 3; 3 of 3 green once reverted | `fault-g10-2269.txt` |

A first try for hel2269 (awaiting the comparison read before the stream loop) left the test green and is not counted.

| Group | File | Edit | Went red | Output |
| ----- | ---- | ---- | -------- | ------ |
| G1 hel1582 sheet motion | `shared/motion/BottomSheet.css` | the Subtle entrance uses the moving animation | the sheet `Modal motion` test: `subtle/light: exactly the sheet's own entrance` | `eval1-faults-a.txt` (evaluator) |
| G1 hel1582 kept dark pass | `theme/theme.colors.css` | dark `--app-overlay` transparent | the sheet `Modal motion` test at the backdrop colour (`Expected: not "rgba(0, 0, 0, 0)"`); the dark pass runs first, so no light pass ran in this output | `r4-overlay-dark.txt` |
| G1 hel1582 `N fields` | `shared/ui/SchemaFieldViewer.css` | phone filter field 22px high | both phone `N fields` tests: `bisected y-axis hit extent must clear ... 43.75` | `fault-g1-sheet.txt` |

## One theme, second group (G1)

CSS faults were one temporary stylesheet imported from `main.tsx`; TSX faults were edits in place. All reverted
(`git status --short frontend` clean). Outputs `fault-g1r3-a` to `-e` (`.txt` and `.json`). Many faults were planted at
once, so each row was re-read against the failing line; rows where another fault of the same run could explain the red,
or where the test stopped before its own check, were planted again alone (`r4-single`). Where a row's test stayed green
in an earlier run and went red once its fault was added (320px fit, 700px widths, provenance popover), that difference is
the proof.

| Check (kept test) | Fault | First error of the kept test | Output |
| ----------------- | ----- | ---------------------------- | ------ |
| hel1668 item 1, deep link and narrowing | `PipelineMobileLayout.tsx` never deletes `?step=` | `toBeNull` (both, 3 sizes) | a |
| hel1668 item 2, toast | `dialog .toast--error { min-height: 70vh }` | `toast overlaps no sheet control` | a |
| hel1668 item 3, Escape | `usePortalPopover.ts` no focus return on Escape | `toBeFocused` | a |
| hel1668 item 4, fits above | Output schema panel `margin-bottom: -120px` | `opens above the trigger` | b |
| hel1668 item 4, tall | Output schema panel `margin-top: 90px` | `inside the viewport` | a |
| hel1668 item 4, phone | Output schema panel `max-height: none` | `ends above the bottom nav` (375 and 768) | `r4-single` |
| hel1668 item 6, copy | `laneLayout.ts` subtitle `off <step>` | `toHaveText` (5 sizes) | a |
| glass: five tabs | `.bottom-nav__label { opacity: 1 }` | `/home: Dashboards label hidden` | a |
| glass: tap targets | `.bottom-nav__tab { max-height: 40px }` | `Home height` | a |
| glass: fit at 320 | `.bottom-nav__lozenge { min-width: 90px }` | `Home lozenge inside its own tab` | d |
| glass: icon box | active tab icon 30px | `toBe` | a |
| glass: even spacing | first tab `margin-left: 14px` | `gaps [...]` | a |
| glass: free, beta, owner menus | overlay CTA and link renamed; menu item `Usage report` | `toBeVisible`; timeout on the link; `toHaveText` | b |
| glass: refreshed line | `.dashboard-refresh-line { margin-left: 5px }` | `toBe(12)` | a |
| mobile dashboard: insets, edge, chips, last card | padding 40px; chip row margin; `::after` 30px; nav moved up 140px | `toBeLessThanOrEqual`, `toBeCloseTo`, `toBeGreaterThanOrEqual` | a |
| mobile dashboard: stack and zoom widget | `PanelList.tsx` zoom widget on phone too | `toHaveCount` (375, 600, 768) | a |
| hel1573 full | list rows `animation-delay: 0` | `stagger delays` | b |
| hel1573 subtle, off, os-reduce | `data-motion` forced `full` | `moving animations longer than 0.01ms` | b |
| hel1584 four modes | the two faults above, on `.panel-grid-card` for full | `toEqual` (full); `moving animations` | b |
| hel2078 pinned header | `.folder-table__pin { position: static }` | `toBeGreaterThanOrEqual` | a |
| hel2078 rename pinned | rename input `min-width: 600px` | `toBeLessThanOrEqual` | b |
| hel2078 touch floor, side lists | 24px menu trigger, no expander | `bisected y-axis hit extent` | a |
| hel2078 overview widths | static pin (390); table 1400px wide at 641-767 (700); wider table from 768 | `trigger left at scroll end`; `toBe` | c |
| hel2078 desktop boxes | the 24px trigger | `header and menu boxes` (6) | `r4-single` |
| hel2078 folder requests | `usePickerFolders.ts` also loads source folders on desktop | `toEqual` | a |
| hel2107 heights and Unfiled | header pin `padding-top: 14px`; sheet folder title `padding-left: 24px` | `folder header height`; `Unfiled text starts at ...` | a |
| hel1759 editor save | `DashboardAppearanceEditor.tsx` `disabled={isSaving}` | `toBe` | b |
| hel1759 Shift+Tab, forward Tab | `usePortalPopover.ts` no return; Tab goes to the trigger | `toBeFocused`; `not.toBeFocused` (desktop light, phone dark) | b |
| hel1759 hidden trigger | `.dashboard-appearance-editor { display: block }` | `toHaveCount(0)`, received 1 | c |
| hel1646 four checks | `DashboardRefreshLine.tsx` reservation inverted | `a slot exists ...`; `no slot at any frame` | b |
| hel2030 with key numbers | strip `margin-bottom: 12px` | `timeline shift` (both sizes) | `r4-single` |
| hel2030 with no key numbers | an empty strip rendered | `no strip rendered` | b |
| hel1756 | popover `min-height: 600px` | `popover inside the viewport ...` (3 sizes) | c |
| hel2042 (8 tests) | `ReviewDetails.tsx` prints the raw value while collapsed, button unchanged | the ids are visible in the default view (`not.toContain(id)`) | `r4-single` |
| hel2043 patch and dashboard | `OutcomeView.tsx` `Done`, `Declined` | `toBeVisible` (all 14) | c |
| hel2010 panel, confirm, modal | TLS and paging warnings `margin-top: 30px` | `expected 12, measured 30`; `expected 8, measured 38` | c, e |
| hel1875 | `AiNotice.tsx` renders the sentence twice | strict mode: resolved to 2 | c |
| hel514 round trip | `GoogleSheetsGrantPanel.tsx` connected text changed | `toBeVisible` | c |
| hel2097 names the item and its sheet | sheet buttons `height: 30px` | `Raw height` (3 tables). A title fault stops earlier, at the helper that finds the dialog by that title | `r4-single` |
| hel2034 three checks | `.add-source-modal__field { margin-bottom: 6px }` | `expected 16, measured 22` | c, e |
| G2 render, the kept 390px dark case | on dark textures at 430px and below, a gradient layer on the panel card | `no scrim layer on the card` (`texture-grain dark 390px`; the light phone case stays green) | `fault-g2-phone` |

First tries that stayed green, then replaced by a better fault above: `margin-top` on the bottom-anchored schema panel
and on the provenance popover; an 8px nav label font (still truncated) and a lozenge margin; `display: block` on the
hidden editor before the test waited for the trigger.

## Fixed test: saved data below an AI step (hel1632)

| Check (kept test) | Fault | First error of the kept test | Output |
| ----------------- | ----- | ---------------------------- | ------ |
| `an Output below an AI step shows its saved data labelled stale` | `LiveOutputColumn.tsx` drops the marker once the saved rows have arrived | `getByLabel('Output is stale')` not found, after the saved row is shown (with and without a 3 s delay on the reply) | `../copy-prepared-test-database/evidence/red-hel1632-stale-label.txt` |

The 768px sweep file (`hel1582-sweep-768.spec.ts`): 2 passed with `HELIO_E2E_SLOW=1` (`sweep768-slow.txt`), 2 skipped
without it (`sweep768-noslow.txt`).
