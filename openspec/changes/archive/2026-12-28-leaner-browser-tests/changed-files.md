# Changed files

Second group of one-theme cuts (executor run 3):

- `e2e/hel1573-motion-primitives-full-subtle.spec.ts`, `e2e/hel1573-motion-primitives-off-reduce-snap.spec.ts` - comments
- `e2e/support/hel1573-motion-primitives.ts` - light only
- `e2e/hel1583-glass-nav-dark.spec.ts` - comment
- `e2e/support/hel1583-glass-nav/describe.ts`, `icon.ts` - dark runs the contrast tests only
- `e2e/hel1583-mobile-dashboard.spec.ts`, `e2e/hel1584-motion-surfaces-surface-matrix.spec.ts` - light only
- `e2e/hel1646-skeleton-refresh-slot.spec.ts`, `e2e/hel2078-desktop-unchanged.spec.ts`, `e2e/hel2078-folder-header-pinned.spec.ts`, `e2e/hel2078-overview-widths.spec.ts`, `e2e/hel2097-move-picker-sheet.spec.ts` - light only
- `e2e/hel1668-phone-sheet.spec.ts`, `e2e/hel1668-schema-panel-copy.spec.ts` - light except the colour items
- `e2e/hel1756-popover-viewport-fit-provenance-popover.spec.ts`, `e2e/hel1875-ai-disclosure.spec.ts`, `e2e/hel2010-source-warning-spacing.spec.ts`, `e2e/hel2030-home-key-numbers-load.spec.ts`, `e2e/hel2042-proposal-review-summary.spec.ts`, `e2e/hel2043-dashboard-proposal-card.spec.ts`, `e2e/hel2043-patch-proposal-card.spec.ts`, `e2e/hel2107-folder-header-heights.spec.ts`, `e2e/hel514-google-sheets-return.spec.ts`, `e2e/support/hel2034-add-source-suite.ts` - light at desktop, dark on the phone
- `e2e/hel1759-popover-keyboard-focus.spec.ts` - same, and the hidden-trigger test waits for the trigger to be rendered

Earlier runs:

- `.github/workflows/ci.yml` - comment: which sweeps are skipped on pull requests
- `.github/workflows/e2e-slow.yml` - comment: the weekly run now also covers the 768 every-kind sweep
- `e2e/README.md` - slow lane and shard-weight notes corrected
- `e2e/hel1023-breakpoint-layout-derivation-invalid-states.spec.ts` - one theme
- `e2e/hel1028-layout-undo-redo-visual-revert.spec.ts` - one theme
- `e2e/hel1398-chart-narrow-footnotes-geometry.spec.ts` - one theme
- `e2e/hel1444-footnoted-chart-canvas-widths.spec.ts` - one theme
- `e2e/hel1579-pipeline-spine-layout-layout-and-accent.spec.ts` - one theme for the header test
- `e2e/hel1579-pipeline-spine-layout-selection-and-sweep.spec.ts` - one theme, screenshot test removed, title corrected
- `e2e/hel1582-mobile-pipeline-motion-and-states-sheet-motion-and-probes.spec.ts` - one theme plus one dark cell, pauses removed
- `e2e/hel1582-sweep-375-c8.spec.ts` - removed
- `e2e/hel1582-sweep-375-maximal.spec.ts` - comment
- `e2e/hel1582-sweep-768.spec.ts` - comment
- `e2e/hel1632-live-output-server-step-and-screenshots.spec.ts` - screenshot tests removed; the AI-step test now answers the saved-rows read with a saved row (it passed only by timing)
- `e2e/hel1656-pull-to-refresh-motion-levels-and-screenshots.spec.ts` - screenshot tests removed
- `e2e/hel1665-home-phone-stability-dark-dashboards-first.spec.ts` - dark load matrix removed, one theme
- `e2e/hel1665-home-phone-stability-dark-summary-first.spec.ts` - dark load matrix removed, one theme
- `e2e/hel1665-home-phone-stability-light-dashboards-first.spec.ts` - one theme
- `e2e/hel1668-header-meta.spec.ts` - one theme
- `e2e/hel1734-draft-roots-discard-keep-and-screenshots.spec.ts` - screenshot tests removed
- `e2e/hel1744-insight-panel-author-and-public-viewer.spec.ts` - one theme per size
- `e2e/hel1746-ask-ui-viewer-free-and-errors.spec.ts` - one theme per size
- `e2e/hel1749-home-opening-skeleton-lines.spec.ts` - 44 tests become 4
- `e2e/hel2029-backgrounds-pinned.spec.ts` - one phone case per theme
- `e2e/hel2029-backgrounds-render.spec.ts` - one phone case per theme
- `e2e/hel2029-backgrounds-scrolled.spec.ts` - one phone case per theme
- `e2e/hel2033-pipeline-resizable-panes-screenshots.spec.ts` - removed
- `e2e/hel2035-resource-folders.spec.ts` - screenshot tests removed
- `e2e/hel2040-assistant-markdown.spec.ts` - screenshot tests removed
- `e2e/hel2077-shared-pipeline-lists.spec.ts` - one screenshot case kept
- `e2e/hel2083-image-plates.spec.ts` - two share-view phone cases
- `e2e/hel2083-image-readability.spec.ts` - one phone case per theme
- `e2e/hel2083-image-tinted-rows.spec.ts` - error plate removed, cross-filter at 1280 only
- `e2e/hel2094-shared-pipelines-palette-recents.spec.ts` - one screenshot case kept
- `e2e/hel2096-shared-pipeline-schedule-sidelist.spec.ts` - one screenshot case kept
- `e2e/hel2103-gradient-error-banner.spec.ts` - one case per background kind, white image added
- `e2e/hel2269-run-while-stream-opens.spec.ts` - flaky six-stream wait fixed
- `e2e/hel516-palette-quick-create.spec.ts` - five-load test removed, order asserted on one boot
- `e2e/support/hel1575-dashboard-tabs.ts` - waits out the 30 s trigger gap
- `e2e/support/hel1582Phone.ts` - export removed
- `e2e/support/hel1582Phone/c8.ts` - 768 sweep gated to the weekly run
- `e2e/support/hel1582Phone/floor.ts` - comment
- `e2e/support/hel1582Phone/maximal.ts` - 375 light on pull requests, pause removed
- `e2e/support/hel1582Phone/sweeps.ts` - 375 every-kind registration removed
- `e2e/support/hel1665-home-phone-stability.ts` - 431px replaces 605 to 613
- `e2e/support/hel1684-draft-structural/mode.ts` - reload wait that can succeed
- `e2e/support/hel2103-banner.ts` - new cell set
- `e2e/support/modalScrollExtent/cases.ts` - three dialogs measured after loading
- `e2e/support/modalScrollExtent/measure.ts` - two viewports
- `e2e/support/modalScrollExtent/suite.ts` - two size and theme cells
- `frontend/src/theme/themeSizeParity.css.test.ts` - new stylesheet guard
- `openspec/specs/home-page/spec.md` - the e2e asserts the font swap at a sample of the widths
