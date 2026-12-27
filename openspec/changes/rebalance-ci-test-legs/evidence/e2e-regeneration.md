# Regenerating `e2e/shard-weights.tsv` (HEL-2263)

54 `main` runs: the 44 of the previous table's `# Runs:` line, then the ten clean `main` runs since (green on attempt 1
with 14 reports):

| Run | commit | branch | event | attempt | result | reports |
| --- | --- | --- | --- | --- | --- | --- |
| 51721806017 | a1e7600e2 | main | push | 1 | success | 14 |
| 51729167983 | a3fb755b5 | main | push | 1 | success | 14 |
| 51739010059 | e401f67d5 | main | push | 1 | success | 14 |
| 51750891981 | 6f3ac786c | main | push | 1 | success | 14 |
| 51866728757 | fef23d2dd | main | push | 1 | success | 14 |
| 51872088642 | ca0b53247 | main | push | 1 | success | 14 |
| 51899300766 | 538c5bc97 | main | push | 1 | success | 14 |
| 52009742991 | 79437e2f6 | main | push | 1 | success | 14 |
| 52016547302 | 01776fa43 | main | push | 1 | success | 14 |
| 52023564505 | 3e0b46921 | main | push | 1 | success | 14 |

Artifacts are in `$N/art/<run>/` (`$N` is `.concertino/scratch/HEL-2263/new` in the main checkout); `$N/list.json` is
`playwright test --list` of this tree. CI keeps artifacts for 14 days, so the oldest runs can no longer be downloaded.

```bash
runs="$(git show <base>:e2e/shard-weights.tsv | sed -n 's/^# Runs: //p') 51721806017 51729167983 51739010059 51750891981 51866728757 51872088642 51899300766 52009742991 52016547302 52023564505"
dirs=""; for r in $runs; do dirs="$dirs $N/art/$r"; done
node scripts/e2e-shard.mjs weights --legs 14 --list $N/list.json $dirs > e2e/shard-weights.tsv
```

Run twice into two files: byte-identical (`cmp` exit 0). Generator stderr was empty both times (no result re-attributed
or dropped). Rows:
```
344
0db2c6ce5223f29a052055843a8f82cdc28d530113147966c5e0ea3f7fa3f76f  e2e-gen1.tsv
0db2c6ce5223f29a052055843a8f82cdc28d530113147966c5e0ea3f7fa3f76f  e2e-gen2.tsv
```

## `DEV_PORT=7695 node scripts/e2e-shard.mjs plan` (14 legs): no `defaulted` and no `stale` line

```
leg 1/14: 24 files, 1714s weighted
    34s  auth-cookie-migration.spec.ts
    43s  hel1169-network-vs-rejection-reconcile-a11y.spec.ts
   111s  hel1172-multi-denial-toast-rows-and-alignment.spec.ts
    61s  hel1306-chart-reference-lines-render.spec.ts
    22s  hel1562-landing-page.spec.ts
    57s  hel1566-chart-defaults.spec.ts
    87s  hel1584-motion-surfaces-grid-entrance-and-feedback.spec.ts
    48s  hel1585-document-never-scrolls-route-tour.spec.ts
    34s  hel1668-editor-phone-refresh.spec.ts
    78s  hel1738-refresh-during-first-load.spec.ts
    26s  hel1773-viewer-grantee-dashboard-editor-owner-stranger.spec.ts
   122s  hel1774-modal-scroll-pipeline-dialogs.spec.ts
    97s  hel2028-panel-groups.spec.ts
    73s  hel2043-proposal-card-refresh.spec.ts
     1s  hel2043-table-own-writes.spec.ts
     8s  hel2064-live-grid-locator.spec.ts
   159s  hel2083-image-plates.spec.ts
    22s  hel2097-move-picker-hit-areas.spec.ts
   347s  hel2103-gradient-error-banner.spec.ts
    11s  hel2216-feature-flag-sheets-tile.spec.ts
    15s  hel564-gcs-source.spec.ts
    67s  hel604-webhook-source.spec.ts
    52s  hel908-tail-attach.spec.ts
   139s  state-surface-contrast-guard-overlays-chrome.spec.ts
leg 2/14: 24 files, 1716s weighted
    34s  hel1096-run-to-update-affordance.spec.ts
   122s  hel1444-footnoted-chart-canvas-widths.spec.ts
    48s  hel1566-chart-words.spec.ts
    79s  hel1574-shell-rail-rail-and-list.spec.ts
    97s  hel1575-dashboard-tabs-warm-and-palette-warm-cache.spec.ts
   140s  hel1578-home-changed-dot.spec.ts
    22s  hel1632-live-output-baseline-burst-and-stale.spec.ts
    67s  hel1642-home-phone-timeline.spec.ts
     6s  hel1643-run-events-reconnect.spec.ts
    57s  hel1656-pull-to-refresh-motion-levels-and-screenshots.spec.ts
   160s  hel1733-draft-outputs-shapes-phone.spec.ts
    13s  hel1743-insight-refresh.spec.ts
    51s  hel1746-ask-ui-dashboard-drawer.spec.ts
   341s  hel1749-home-opening-skeleton-lines.spec.ts
    15s  hel1773-viewer-grantee-dashboard-viewer-read-only.spec.ts
    34s  hel1835-no-update-depth-loop-on-load.spec.ts
    88s  hel1837-grantee-schedule-chip.spec.ts
     4s  hel1861-share-token-header.spec.ts
    73s  hel1880-form-enter-submit.spec.ts
    21s  hel1905-deleted-output-preview.spec.ts
    26s  hel2043-table-board.spec.ts
   112s  hel2079-move-focus-lists.spec.ts
    44s  hel2269-run-while-stream-opens.spec.ts
    62s  state-surface-contrast-guard-narrow-1000.spec.ts
leg 3/14: 25 files, 1714s weighted
    30s  hel1090-form-panel-assembled-a11y-aria-live.spec.ts
    54s  hel1306-chart-reference-lines-editor.spec.ts
    28s  hel1457-stale-tab-layout-save.spec.ts
    49s  hel1512-category-axis-labels.spec.ts
   140s  hel1575-dashboard-tabs-idle-device.spec.ts
   266s  hel1582-sweep-375-maximal.spec.ts
    98s  hel1582-sweep-768.spec.ts
     2s  hel1591-landing-rects.spec.ts
    84s  hel1715-email-verification.spec.ts
    22s  hel1735-feature-hover-row-actions-reveal.spec.ts
    40s  hel1775-output-editor-chart-fills-card.spec.ts
    75s  hel1783-shared-dashboard-tabs.spec.ts
    59s  hel1838-viewer-beta-upsell.spec.ts
     6s  hel1923-completion-stale-session.spec.ts
    15s  hel2028-panel-group-roles.spec.ts
    70s  hel2033-pipeline-resizable-panes-screenshots.spec.ts
    21s  hel2034-panel-header-box.spec.ts
    37s  hel2038-converse-cutoff-recovery.spec.ts
   113s  hel2040-assistant-markdown.spec.ts
   161s  hel2078-overview-widths.spec.ts
   124s  hel2083-image-readability.spec.ts
    47s  hel2213-rest-connector-list-failure.spec.ts
    96s  hel514-google-sheets-connector-list.spec.ts
    13s  hel588-cross-filter-panels-truncation-disclosure.spec.ts
    64s  state-surface-contrast-guard-narrow-1160.spec.ts
leg 4/14: 25 files, 1714s weighted
    53s  hel1277-output-history-scrubber.spec.ts
   105s  hel1392-remount-request-burst.spec.ts
    92s  hel1398-chart-narrow-footnotes-geometry.spec.ts
    41s  hel1572-appearance-preferences-type-style-no-flash.spec.ts
    69s  hel1582-mobile-pipeline-fit-and-touch-fit-and-sheet.spec.ts
   116s  hel1582-sweep-390.spec.ts
    12s  hel1587-public-viewer-layout.spec.ts
    65s  hel1631-draft-mode-server-step-and-navigation.spec.ts
    77s  hel1734-draft-roots-discard-keep-and-screenshots.spec.ts
    30s  hel1781-ask-shared-dashboard.spec.ts
    22s  hel1784-editor-form-submit.spec.ts
    45s  hel1791-compact-counter-stack-height-editor-and-per-kind.spec.ts
   256s  hel2029-backgrounds-render.spec.ts
   161s  hel2029-backgrounds-scrolled.spec.ts
   143s  hel2035-resource-folders.spec.ts
    21s  hel2040-refinement-dialog-markdown.spec.ts
   127s  hel2043-open-page.spec.ts
    51s  hel2047-audit-server-sort.spec.ts
    37s  hel2053-ask-title-names-panel.spec.ts
    15s  hel2078-move-picker-pinned.spec.ts
    59s  hel2120-text-contrast-phone-light.spec.ts
    28s  hel2181-add-source-brand-tiles.spec.ts
     8s  hel2227-sheets-edit-range.spec.ts
    80s  hel2235-edit-source-row-cap-notice.spec.ts
     1s  state-surface-contrast-guard-hovered-ancestor.spec.ts
leg 5/14: 24 files, 1713s weighted
   166s  hel1028-layout-undo-redo-visual-revert.spec.ts
    16s  hel1230-drag-then-create-persists.spec.ts
    74s  hel1305-chart-time-axis-dashboard.spec.ts
    58s  hel1444-footnoted-chart-canvas-inline-control.spec.ts
   119s  hel1566-chart-labels-edge.spec.ts
    31s  hel1572-appearance-preferences-type-style-saves.spec.ts
    41s  hel1573-motion-grid-chart-grid.spec.ts
   108s  hel1573-motion-primitives-off-reduce-snap.spec.ts
   129s  hel1575-dashboard-tabs-dot-other-user.spec.ts
    44s  hel1577-session-check-failure.spec.ts
    20s  hel1584-motion-perf.spec.ts
    12s  hel1633-panel-grid-ready.spec.ts
   236s  hel1665-home-phone-stability-dark-dashboards-first.spec.ts
    83s  hel1735-feature-hover-desktop-hover.spec.ts
    89s  hel1774-modal-scroll-pipeline-editor.spec.ts
    22s  hel2029-backgrounds-wiring.spec.ts
    36s  hel2034-steps-lane-clearance.spec.ts
    72s  hel2035-resource-folders-layout.spec.ts
   152s  hel2043-refresh-matrix.spec.ts
    57s  hel2077-shared-pipeline-lists.spec.ts
    63s  hel2078-phone-sheet-folders.spec.ts
    49s  hel527-bigquery-source.spec.ts
    28s  hel588-cross-filter-panels-table-narrowing-and-indicator.spec.ts
     8s  hel908-trunk-reorder-drag.spec.ts
leg 6/14: 25 files, 1713s weighted
    33s  hel1003-actions-menu-keyboard-reach.spec.ts
    26s  hel1094-sse-fan-out-panel-refresh.spec.ts
    92s  hel1172-multi-denial-toast-overflow-fade.spec.ts
    25s  hel1189-output-panel-controls-live.spec.ts
    52s  hel1275-metric-delta-sparkline.spec.ts
   103s  hel1573-motion-primitives-full-subtle.spec.ts
    61s  hel1575-dashboard-tabs-warm-and-palette-tabs.spec.ts
    16s  hel1575-delayed-restore-no-update-loop.spec.ts
     1s  hel1575-switch-measurement.spec.ts
    41s  hel1582-mobile-pipeline-motion-and-states-state-contrast.spec.ts
   137s  hel1583-glass-nav-dark.spec.ts
   148s  hel1584-motion-surfaces-surface-matrix.spec.ts
    35s  hel1631-draft-mode-burst-discard-save.spec.ts
   234s  hel1668-phone-sheet.spec.ts
    62s  hel1705-live-output-refresh.spec.ts
    18s  hel1822-auto-run-trigger-badge.spec.ts
    12s  hel1907-edit-source-settings.spec.ts
    72s  hel2039-chat-opens-at-latest.spec.ts
   168s  hel2043-dashboard-proposal-card.spec.ts
   116s  hel2079-move-focus-tables.spec.ts
    74s  hel2097-move-picker-desktop.spec.ts
    51s  hel2185-picker-url-fast-back.spec.ts
    45s  hel2286-dataset-rows-load-error.spec.ts
    84s  hel514-google-sheets-form.spec.ts
     7s  hel908-step-card-split.spec.ts
leg 7/14: 24 files, 1714s weighted
   117s  hel1023-breakpoint-layout-derivation-invalid-states.spec.ts
    52s  hel1331-history-payloads-toggle.spec.ts
    11s  hel1345-rootid-step-placement.spec.ts
    50s  hel1572-appearance-preferences-motion-tap-targets.spec.ts
    71s  hel1575-reload-after-edit.spec.ts
   107s  hel1582-sweep-375-c8.spec.ts
    26s  hel1583-home-375.spec.ts
    16s  hel1634-logout-user-switch.spec.ts
    10s  hel1657-layout-save-last-saved.spec.ts
   232s  hel1665-home-phone-stability-dark-summary-first.spec.ts
    61s  hel1678-home-large-font.spec.ts
   186s  hel1774-modal-scroll-shell.spec.ts
    35s  hel1818-compact-counter-single-error.spec.ts
    63s  hel1819-form-live-region-gap.spec.ts
    25s  hel1863-revoked-creator-output-panel.spec.ts
    90s  hel1875-ai-disclosure.spec.ts
   124s  hel2033-pipeline-resizable-panes-fit-and-chart.spec.ts
    33s  hel2041-tool-step-sentences.spec.ts
   143s  hel2042-proposal-review-summary.spec.ts
    40s  hel2083-image-background.spec.ts
    83s  hel2172-warm-output-settings-elsewhere.spec.ts
    47s  hel503-palette-global-resource-search.spec.ts
    18s  hel568-s3-source.spec.ts
    74s  hel583-multi-object-source.spec.ts
leg 8/14: 25 files, 1713s weighted
    16s  hel1007-multi-root-reorder.spec.ts
    14s  hel1085-form-field-renderers-keyboard.spec.ts
    46s  hel1572-appearance-preferences-density-numerals.spec.ts
   117s  hel1583-glass-nav-light.spec.ts
    69s  hel1661-viewer-run-controls.spec.ts
   230s  hel1665-home-phone-stability-light-summary-first.spec.ts
   188s  hel1684-draft-structural-phone-and-kept.spec.ts
    82s  hel1692-table-header-touch-scroll.spec.ts
    26s  hel1704-narrow-preview-title.spec.ts
     1s  hel1716-api-counter.spec.ts
   102s  hel1744-insight-panel-author-and-public-viewer.spec.ts
    64s  hel1762-popover-clears-bottom-nav.spec.ts
    41s  hel1794-viewer-read-only-viewer-flow.spec.ts
    17s  hel1899-rest-form-pagination.spec.ts
    52s  hel2028-panel-group-editing.spec.ts
    50s  hel2034-add-source-spacing.desktop.spec.ts
    61s  hel2043-proposal-card-follow-link.spec.ts
   142s  hel2078-folder-header-pinned.spec.ts
    33s  hel2080-home-glyph-fit.spec.ts
    35s  hel2096-shared-pipeline-schedule-sidelist.spec.ts
    76s  hel2108-folder-move-error.spec.ts
   126s  hel2120-text-contrast-desktop.spec.ts
    94s  hel519-recent-navigation.spec.ts
     6s  hel908-trunk-reorder-order.spec.ts
    25s  hel910-pipeline-to-dashboard-flow.spec.ts
leg 9/14: 24 files, 1714s weighted
    24s  hel1023-breakpoint-layout-derivation-valid-layout.spec.ts
    49s  hel1080-dataset-row-grid-live.spec.ts
    32s  hel1305-chart-time-axis-narrow-labels.spec.ts
    47s  hel1311-heatmap-histogram-charts-editor.spec.ts
    11s  hel1510-output-editor-table-overflow.spec.ts
    19s  hel1573-motion-grid-chart-entrance.spec.ts
   143s  hel1575-dashboard-tabs-dot-own-edit.spec.ts
   191s  hel1583-mobile-dashboard.spec.ts
    27s  hel1608-spine-count-overlap-compact-row-and-mode.spec.ts
    73s  hel1715-email-verification-states.spec.ts
    62s  hel1756-popover-viewport-fit-appearance-editor.spec.ts
   100s  hel1756-popover-viewport-fit-provenance-popover.spec.ts
   127s  hel1759-popover-keyboard-focus.spec.ts
    16s  hel1790-hover-probe.spec.ts
   119s  hel2010-source-warning-spacing.spec.ts
    94s  hel2030-home-key-numbers-load.spec.ts
   223s  hel2033-pipeline-resizable-panes-handles.spec.ts
    10s  hel2054-confirm-row-narrow.spec.ts
    73s  hel2094-shared-pipelines-palette-recents.spec.ts
    35s  hel2125-audit-id-focus-ring.spec.ts
    52s  hel2185-picker-url-lifecycle.spec.ts
    41s  hel510-keyboard-shortcuts.spec.ts
    61s  hel773-top-anchored-mobile-nav-sheet-scrim-motion-and-reopen.spec.ts
    85s  state-surface-contrast-guard-routes-light.spec.ts
leg 10/14: 24 files, 1713s weighted
   218s  focus-presence-guard.spec.ts
    49s  hel1398-chart-narrow-footnotes-measure.spec.ts
     9s  hel1521-lane-picker-dependents.spec.ts
    40s  hel1575-dashboard-tabs-warm-and-palette-palette.spec.ts
   191s  hel1582-mobile-pipeline-motion-and-states-sheet-motion-and-probes.spec.ts
    72s  hel1608-spine-count-overlap-menu-and-markers.spec.ts
   127s  hel1646-skeleton-refresh-slot.spec.ts
    27s  hel1661-grantee-source-banner.spec.ts
   146s  hel1668-schema-panel-copy.spec.ts
    94s  hel1733-draft-outputs-shapes-drafts-live-output-and-discard.spec.ts
    73s  hel1735-feature-hover-touch-tap.spec.ts
    86s  hel1746-ask-ui-output-sheet-and-narrow.spec.ts
    11s  hel1757-web-fonts-local.spec.ts
    60s  hel1780-shared-dashboard-panel-features.spec.ts
    29s  hel1782-viewer-shell.spec.ts
    53s  hel1791-compact-counter-stack-height-owner-geometry-and-messages.spec.ts
    63s  hel2029-backgrounds-header.spec.ts
    47s  hel2034-add-source-spacing.phone.spec.ts
    24s  hel2078-deeplink-pipelines-list.spec.ts
   122s  hel2078-desktop-unchanged.spec.ts
    39s  hel2082-home-neutral-glyph.spec.ts
    16s  hel2097-move-picker-sheet-states.spec.ts
    19s  hel2113-form-schema-request-count.spec.ts
    98s  hel2120-text-contrast-crossfilter.spec.ts
leg 11/14: 25 files, 1715s weighted
    16s  hel1010-completion-token-transport.spec.ts
    14s  hel1088-compact-counter-chrome.spec.ts
    52s  hel1260-orphan-owner-repair.spec.ts
    28s  hel1304-output-charttype-render.spec.ts
    29s  hel1307-conditional-formatting.spec.ts
    18s  hel1390-chart-tail-aggregate-live.spec.ts
   128s  hel1579-pipeline-spine-layout-layout-and-accent.spec.ts
    40s  hel1583-refresh-line-no-shift.spec.ts
     4s  hel1585-document-never-scrolls-guard-preconditions.spec.ts
     5s  hel1624-direct-load-selection.spec.ts
   147s  hel1632-live-output-server-step-and-screenshots.spec.ts
    46s  hel1648-pipeline-scoped-source-sample.spec.ts
    75s  hel1733-draft-outputs-shapes-drafts-kept-drafts.spec.ts
    51s  hel1763-output-editor-preview-scroll.spec.ts
    94s  hel1774-modal-scroll-pipeline-palettes.spec.ts
    38s  hel1786-shared-dashboard-freshness-role-refresh.spec.ts
   192s  hel2029-backgrounds-pinned.spec.ts
   215s  hel2043-patch-proposal-card.spec.ts
    63s  hel2063-quick-launcher-send-fit.spec.ts
    60s  hel2161-google-signin-button.spec.ts
    24s  hel2171-deleted-panel-edits.spec.ts
    99s  hel2172-warm-output-settings-this-tab.spec.ts
    71s  hel2274-connector-address.spec.ts
   121s  hel514-google-sheets-return.spec.ts
    85s  hel587-newest-object-source.spec.ts
leg 12/14: 25 files, 1713s weighted
    68s  hel1065-pin-toggle-css-fixes.spec.ts
    55s  hel1079-dataset-management-ui-live.spec.ts
    37s  hel1087-form-submit-path.spec.ts
    23s  hel1090-form-panel-assembled-a11y-keyboard-focus.spec.ts
    66s  hel1311-heatmap-histogram-charts-render.spec.ts
    49s  hel1517-chart-followups.spec.ts
    88s  hel1574-shell-rail-folders-and-phone.spec.ts
    20s  hel1591-landing-hotspots.spec.ts
   113s  hel1675-shared-hover.spec.ts
   153s  hel1681-refresh-control.spec.ts
   206s  hel1684-draft-structural-desktop.spec.ts
    58s  hel1716-password-reset.spec.ts
     8s  hel1744-insight-panel-free-tier-upsell.spec.ts
    40s  hel1774-modal-scroll-dashboard-dialogs.spec.ts
    77s  hel1774-modal-scroll-dashboard-panels.spec.ts
    31s  hel1794-viewer-read-only-scan-self-test-and-editor.spec.ts
    81s  hel2029-backgrounds-maskless.spec.ts
    46s  hel2029-backgrounds-seam.spec.ts
     1s  hel2043-card-output-names.spec.ts
    27s  hel2048-home-output-kind-glyph.spec.ts
   193s  hel2083-image-tinted-rows.spec.ts
    11s  hel2111-contrast-guard-boot-wait.spec.ts
   110s  hel516-palette-quick-create.spec.ts
    16s  hel588-cross-filter-panels-fullscreen-inspect.spec.ts
   136s  state-surface-contrast-guard-routes-dense.spec.ts
leg 13/14: 25 files, 1715s weighted
    31s  hel1350-chart-compare-picker.spec.ts
    28s  hel1351-aggregated-chart-overlay.spec.ts
    68s  hel1392-remount-staleness.spec.ts
    49s  hel1566-chart-entrance.spec.ts
   204s  hel1575-dashboard-tabs-dot-away.spec.ts
    15s  hel1578-home-page.spec.ts
   115s  hel1582-mobile-pipeline-fit-and-touch-touch-floor-and-states.spec.ts
   106s  hel1668-header-meta.spec.ts
    23s  hel1716-password-reset-request.spec.ts
    45s  hel1717-connector-custom-headers.spec.ts
   153s  hel1733-draft-outputs-shapes-desktop.spec.ts
    91s  hel1746-ask-ui-viewer-free-and-errors.spec.ts
    66s  hel1750-actions-menu-viewport-fit.spec.ts
    58s  hel1752-output-editor-footer-fit.spec.ts
     5s  hel1786-shared-dashboard-freshness-viewer-phone.spec.ts
     4s  hel1859-font-promote.spec.ts
    77s  hel2032-refine-in-ask-dialog.spec.ts
    20s  hel2043-output-board.spec.ts
    14s  hel2106-empty-folder-width.spec.ts
   135s  hel2107-folder-header-heights.spec.ts
    55s  hel2120-text-contrast-phone-dark.spec.ts
    42s  hel2172-warm-output-settings-draft.spec.ts
    81s  hel2225-add-source-row-cap-notice.spec.ts
    35s  hel773-top-anchored-mobile-nav-sheet-anchor-and-tap-targets.spec.ts
   195s  state-surface-contrast-guard-narrow-1100-768.spec.ts
leg 14/14: 25 files, 1713s weighted
    41s  hel1095-optimistic-pending-writing-panel-a11y.spec.ts
    59s  hel1508-chart-time-axis-followups.spec.ts
   113s  hel1579-pipeline-spine-layout-selection-and-sweep.spec.ts
    88s  hel1605-row-delete-confirm.spec.ts
    15s  hel1615-panel-modal-appearance-save-modal-save.spec.ts
    37s  hel1618-form-min-rows.spec.ts
    65s  hel1628-source-sample-label.spec.ts
   154s  hel1656-pull-to-refresh-per-size-pull.spec.ts
   196s  hel1665-home-phone-stability-light-dashboards-first.spec.ts
    80s  hel1685-draft-polish.spec.ts
    13s  hel1724-panel-stack-ready.spec.ts
    45s  hel1734-draft-roots-add-and-remove.spec.ts
    78s  hel2029-backgrounds-color-kind.spec.ts
    23s  hel2029-backgrounds-editor-indicator.spec.ts
    68s  hel2029-backgrounds-editor-share.spec.ts
    49s  hel2034-button-groups.spec.ts
     1s  hel2043-stale-exits.spec.ts
    31s  hel2075-audit-table-stable-widths.spec.ts
   111s  hel2097-move-picker-sheet.spec.ts
    20s  hel2179-partial-undo-message.spec.ts
    55s  hel2185-picker-url-picks.spec.ts
    27s  hel572-chart-click-drilldown.spec.ts
   200s  hel813-mobile-touch-target-floor.spec.ts
     7s  hel958-join-step-editor.spec.ts
   137s  state-surface-contrast-guard-narrow-390.spec.ts
```
