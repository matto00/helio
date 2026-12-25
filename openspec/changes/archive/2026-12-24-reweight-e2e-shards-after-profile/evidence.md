# HEL-2152 evidence: regenerated e2e shard weights

Printed by `gen-evidence.mjs` (copy, with its inputs' raw output, in `.concertino/runs/HEL-2152/evidence/`).

Tree: `c150c80cd` (branch head when generated). Command, run dirs oldest first:

```
npx playwright test --list --reporter=json --project=dev > list.json        # DEV_PORT=7584
node scripts/e2e-shard.mjs weights --list list.json <44 run dirs> > e2e/shard-weights.tsv
```

- stderr of the command: 0 bytes (`weights-stderr.txt`): no result re-attributed, none dropped.
- A second generation is byte-identical: yes.
- `node scripts/e2e-shard.selftest.mjs`: 28 e2e-shard selftest cases passed (`selftest.txt`).
- 338 rows. 338 specs are discovered by the `dev` project; 352 `e2e/*.spec.ts` files are tracked, and
  the other 14 are not run by these legs, so they need no row.

## Start conditions and reading of "sequential"

HEL-2040 (8480421cd) and HEL-2125 (77b392666) are ancestors of the first set A run's commit; 43 counting runs contain both.
"At least 5 sequential main runs" is read as runs in commit order, a run that does not count being skipped and never
replaced by reordering. `profile.md` gives a strictly consecutive set as well, so the reading does not matter.

## Runs used (44)

All push runs of `ci.yml` on main, attempt 1, `success`, 14 clean reports and 14 runner records each
(`confirm.txt`).

| # | run | commit | created (UTC) | attempt |
| -- | -- | -- | -- | -- |
| 1 | 49357901311 | 1a3c8c17a | 2026-12-14 18:15 | 1 |
| 2 | 49392493064 | 792eedfc3 | 2026-12-14 21:04 | 1 |
| 3 | 49408307732 | 50e385fac | 2026-12-14 22:25 | 1 |
| 4 | 49419575016 | 6779ed801 | 2026-12-14 23:27 | 1 |
| 5 | 49441982033 | 1173de3a4 | 2026-12-15 01:52 | 1 |
| 6 | 49457140179 | 546137808 | 2026-12-15 03:42 | 1 |
| 7 | 49614597651 | a894a79a1 | 2026-12-15 18:25 | 1 |
| 8 | 49633151039 | 0811455ee | 2026-12-15 19:55 | 1 |
| 9 | 49692399983 | b2e69a26e | 2026-12-16 01:24 | 1 |
| 10 | 49703902844 | 402e30e4e | 2026-12-16 02:42 | 1 |
| 11 | 49713324085 | 8b0f7e2bc | 2026-12-16 03:50 | 1 |
| 12 | 49718536342 | 5743ea184 | 2026-12-16 04:28 | 1 |
| 13 | 49778189613 | 1d61c7815 | 2026-12-16 10:44 | 1 |
| 14 | 49806825137 | a0e7e124d | 2026-12-16 13:23 | 1 |
| 15 | 49921175604 | 0d0471b64 | 2026-12-16 22:29 | 1 |
| 16 | 49971485185 | 22acce070 | 2026-12-17 03:55 | 1 |
| 17 | 50030726309 | 2a037e2bb | 2026-12-17 10:23 | 1 |
| 18 | 50051287667 | 9b00c2019 | 2026-12-17 12:19 | 1 |
| 19 | 50061347240 | bc6eafd4b | 2026-12-17 13:14 | 1 |
| 20 | 50082974061 | 4255c8995 | 2026-12-17 15:02 | 1 |
| 21 | 50115181706 | adf06228a | 2026-12-17 17:33 | 1 |
| 22 | 50124851872 | 043f27138 | 2026-12-17 18:20 | 1 |
| 23 | 50140140403 | 28643d0cd | 2026-12-17 19:36 | 1 |
| 24 | 50154692632 | e8d8bc2b0 | 2026-12-17 20:51 | 1 |
| 25 | 50186199594 | 4f6e98b31 | 2026-12-17 23:46 | 1 |
| 26 | 50207216793 | aa9c1eb3e | 2026-12-18 02:10 | 1 |
| 27 | 50285973354 | 35fc6d1fc | 2026-12-18 11:29 | 1 |
| 28 | 50390526011 | 572f9d54a | 2026-12-18 21:18 | 1 |
| 29 | 50401006547 | 5fc21aba1 | 2026-12-18 22:23 | 1 |
| 30 | 50886287606 | e40b09aee | 2026-12-21 19:58 | 1 |
| 31 | 50895577839 | d8260a947 | 2026-12-21 20:47 | 1 |
| 32 | 50933026154 | 44cef5165 | 2026-12-22 00:14 | 1 |
| 33 | 50941895767 | 8ba658017 | 2026-12-22 01:09 | 1 |
| 34 | 50951827158 | de75fa4bf | 2026-12-22 02:13 | 1 |
| 35 | 50959858033 | 81bce1272 | 2026-12-22 03:05 | 1 |
| 36 | 51167930242 | 3d3f9808d | 2026-12-22 20:57 | 1 |
| 37 | 51178706427 | cf912ba6a | 2026-12-22 21:49 | 1 |
| 38 | 51187775363 | 37ae812dc | 2026-12-22 22:34 | 1 |
| 39 | 51309935062 | 44937da21 | 2026-12-23 10:30 | 1 |
| 40 | 51408157168 | cb5ad3115 | 2026-12-23 18:34 | 1 |
| 41 | 51477269331 | 4d3988e12 | 2026-12-24 00:53 | 1 |
| 42 | 51489294973 | 240cfaa84 | 2026-12-24 02:12 | 1 |
| 43 | 51558927271 | 8af1ba481 | 2026-12-24 09:47 | 1 |
| 44 | 51569284925 | 211392b7a | 2026-12-24 10:50 | 1 |

## Main runs since 1a3c8c17a not used (36)

A run green only on a later attempt mixes attempts and runners in its reports; a failed or cancelled run does not
count. Attempt is the run's latest attempt number from the API.

| run | commit | attempts | why not used |
| -- | -- | -- | -- |
| 49360144797 | 8480421cd | 2 | attempt 1 failure: e2e (8) failure |
| 49376695552 | 77b392666 | 2 | attempt 1 failure: e2e (14) failure, e2e (8) failure |
| 49459683440 | 3db06dcd6 | 2 | attempt 1 failure: e2e (13) failure |
| 49650389053 | b564d1517 | 2 | attempt 1 failure: e2e (14) failure |
| 49769881389 | d39464a79 | 2 | attempt 1 failure: security failure, e2e (5) failure |
| 49946519906 | 6b17fc47f | 2 | attempt 1 failure: e2e (12) failure |
| 50018749593 | 7107956d3 | 2 | attempt 1 failure: e2e (14) failure |
| 50102613357 | 4c6120fdb | 1 | attempt 1 failure: e2e (14) failure |
| 50167906697 | 10ce3bfb9 | 1 | attempt 1 failure: e2e (7) failure |
| 50196143623 | b21449188 | 2 | attempt 1 failure: e2e (4) failure |
| 50215468590 | cad3fc26e | 2 | attempt 1 failure: e2e (13) failure |
| 50258200911 | b6cbf00bd | 1 | attempt 1 failure: backend (2) failure, e2e (12) failure |
| 50300096712 | 1a3b2c445 | 2 | attempt 1 failure: e2e (14) failure |
| 50773124978 | d8f5cd794 | 2 | attempt 1 failure: e2e (8) cancelled, e2e (2) failure |
| 50786743972 | c47525357 | 2 | attempt 1 failure: backend (2) failure |
| 50838106961 | b0e998b59 | 2 | attempt 1 failure: e2e (2) failure |
| 50858558617 | c3779558d | 2 | attempt 1 failure: e2e (14) failure |
| 50872278384 | 88ca5c2ec | 1 | attempt 1 failure: e2e (14) failure |
| 50918960452 | 497b1431c | 1 | attempt 1 failure: e2e (14) failure |
| 50969486267 | a7a4c4c5d | 1 | attempt 1 failure: e2e (3) failure, e2e (6) failure, e2e (8) cancelled |
| 51064693873 | 991907455 | 1 | attempt 1 failure: e2e (6) failure |
| 51084778537 | 92412ad1e | 1 | attempt 1 failure: e2e (6) failure, e2e (9) failure |
| 51117575407 | 8f571f2f1 | 1 | attempt 1 failure: e2e (9) failure |
| 51137824760 | 12e626cd4 | 1 | attempt 1 failure: e2e (7) failure, e2e (10) failure, backend (1) failure |
| 51214111771 | ed3de9e81 | 1 | attempt 1 failure: backend (1) failure |
| 51272980800 | 8969f98fe | 1 | attempt 1 cancelled: e2e (8) cancelled |
| 51283463755 | 2b4ea63ee | 1 | attempt 1 failure: e2e (12) failure |
| 51296645290 | c7a0af5c9 | 1 | attempt 1 failure: e2e (8) cancelled, backend (1) failure |
| 51332245750 | 4f50199c2 | 1 | attempt 1 failure: e2e (5) cancelled, backend (0) failure |
| 51373922767 | 3d483a317 | 1 | attempt 1 failure: backend (1) failure |
| 51434594615 | f4c9bf578 | 1 | attempt 1 failure: security failure |
| 51446211893 | 33b8fb18a | 2 | attempt 1 cancelled: e2e (8) cancelled |
| 51508782710 | 649078483 | 2 | attempt 1 cancelled: e2e (8) cancelled |
| 51523474877 | 3bb55c670 | 2 | attempt 1 failure: e2e (4) failure |
| 51583486031 | 1d03d8b9f | 2 | attempt 1 failure: backend (2) failure |
| 51673793259 | c150c80cd | 2 | attempt 1 failure: e2e (1) failure |

## Plan before and after (`plan-before.txt`, `plan-after.txt`; `plan 14` on the same tree)

| leg | before files | before s | after files | after s |
| -- | -- | -- | -- | -- |
| 1 | 24 | 1504 | 23 | 1652 |
| 2 | 24 | 1505 | 23 | 1651 |
| 3 | 24 | 1505 | 24 | 1652 |
| 4 | 24 | 1505 | 24 | 1652 |
| 5 | 24 | 1505 | 24 | 1652 |
| 6 | 24 | 1505 | 24 | 1653 |
| 7 | 24 | 1504 | 24 | 1652 |
| 8 | 24 | 1503 | 24 | 1652 |
| 9 | 24 | 1504 | 25 | 1651 |
| 10 | 24 | 1504 | 26 | 1651 |
| 11 | 24 | 1503 | 25 | 1650 |
| 12 | 24 | 1503 | 24 | 1651 |
| 13 | 25 | 1505 | 24 | 1652 |
| 14 | 25 | 1503 | 24 | 1651 |

Planned spread: before 2 s, after **3 s** (limit 15 s). Before, 53 specs had no row and were planned
at the 49 s median; after, 0. The "before" spread is of weights that were partly guesses;
`profile.md` shows what its legs really weigh.

## The specs the ticket names

| spec | old weight | new weight | samples | min | max |
| -- | -- | -- | -- | -- | -- |
| hel2038-converse-cutoff-recovery | 33 | 36 | 44 | 30 | 48 |
| hel2039-chat-opens-at-latest | 90 | 71 | 44 | 45 | 112 |
| hel2040-assistant-markdown | none | 114 | 43 | 84 | 158 |
| hel2040-refinement-dialog-markdown | none | 20 | 43 | 17 | 27 |
| hel2107-folder-header-heights | 102 | 132 | 44 | 118 | 198 |
| hel2125-audit-id-focus-ring | none | 34 | 43 | 23 | 49 |

## Specs that were on the default (53): new weight and sample count

Together 2991 s by the new table, against 2597 s assumed.

| spec | weight | samples |
| -- | -- | -- |
| hel2043-patch-proposal-card | 211 | 28 |
| hel2043-dashboard-proposal-card | 168 | 28 |
| hel2043-refresh-matrix | 150 | 28 |
| hel2042-proposal-review-summary | 138 | 41 |
| hel2043-open-page | 119 | 28 |
| hel2040-assistant-markdown | 114 | 43 |
| hel1566-chart-labels-edge | 111 | 28 |
| hel514-google-sheets-return | 104 | 13 |
| hel2225-add-source-row-cap-notice | 102 | 7 |
| hel1715-email-verification | 86 | 33 |
| hel1875-ai-disclosure | 85 | 20 |
| hel514-google-sheets-connector-list | 85 | 13 |
| hel514-google-sheets-form | 84 | 13 |
| hel2172-warm-output-settings-elsewhere | 83 | 20 |
| hel2172-warm-output-settings-this-tab | 79 | 20 |
| hel2043-proposal-card-refresh | 73 | 28 |
| hel1880-form-enter-submit | 71 | 21 |
| hel2235-edit-source-row-cap-notice | 69 | 2 |
| hel1715-email-verification-states | 68 | 33 |
| hel2043-proposal-card-follow-link | 60 | 28 |
| hel1716-password-reset | 58 | 29 |
| hel2161-google-signin-button | 56 | 32 |
| hel1566-chart-defaults | 55 | 28 |
| hel2185-picker-url-picks | 54 | 17 |
| hel2185-picker-url-lifecycle | 52 | 17 |
| hel2185-picker-url-fast-back | 48 | 17 |
| hel1566-chart-entrance | 47 | 28 |
| hel2213-rest-connector-list-failure | 47 | 9 |
| hel1566-chart-words | 46 | 28 |
| hel1717-connector-custom-headers | 45 | 18 |
| hel1577-session-check-failure | 42 | 35 |
| hel2172-warm-output-settings-draft | 42 | 20 |
| hel527-bigquery-source | 37 | 15 |
| hel2125-audit-id-focus-ring | 34 | 43 |
| hel2041-tool-step-sentences | 29 | 43 |
| hel2181-add-source-brand-tiles | 29 | 18 |
| hel2043-table-board | 25 | 28 |
| hel1716-password-reset-request | 23 | 29 |
| hel2171-deleted-panel-edits | 22 | 27 |
| hel2040-refinement-dialog-markdown | 20 | 43 |
| hel2043-output-board | 20 | 28 |
| hel2179-partial-undo-message | 20 | 24 |
| hel1591-landing-hotspots | 19 | 18 |
| hel568-s3-source | 19 | 2 |
| hel564-gcs-source | 15 | 5 |
| hel2216-feature-flag-sheets-tile | 9 | 6 |
| hel2227-sheets-edit-range | 8 | 5 |
| hel1859-font-promote | 4 | 29 |
| hel1591-landing-rects | 2 | 18 |
| hel1716-api-counter | 1 | 29 |
| hel2043-card-output-names | 1 | 28 |
| hel2043-stale-exits | 1 | 28 |
| hel2043-table-own-writes | 1 | 28 |

## Specs with fewer than 5 samples (2)

| spec | weight | samples | per-run sums (s) |
| -- | -- | -- | -- |
| hel2235-edit-source-row-cap-notice | 69 | 2 | 70, 68 |
| hel568-s3-source | 19 | 2 | 17, 20 |

These weights are low-confidence.

## Specs edited after 1a3c8c17a

332 of 338 discovered specs count as edited, because shared `e2e/support/` files changed: 36 were edited
themselves and 296 only through an import. The full table is `edited-specs.md`. Below: every directly edited
spec, and every import-only one whose gap is 10 s or more. No weight is corrected by hand.

| spec | edit | last edit | new weight | samples | samples with edit | median with edit | gap |
| -- | -- | -- | -- | -- | -- | -- | -- |
| hel1079-dataset-management-ui-live | direct | b6cbf00bd | 55 | 44 | 18 | 57 | +2 |
| hel1392-remount-staleness | direct | 10ce3bfb9 | 68 | 44 | 20 | 69 | +1 |
| hel1579-pipeline-spine-layout-layout-and-accent | direct | 22acce070 | 126 | 44 | 29 | 128 | +2 |
| hel1579-pipeline-spine-layout-selection-and-sweep | direct | 22acce070 | 116 | 44 | 29 | 120 | +4 |
| hel1585-document-never-scrolls-guard-preconditions | direct | 572f9d54a | 4 | 44 | 17 | 4 | 0 |
| hel1585-document-never-scrolls-route-tour | direct | 22acce070 | 47 | 44 | 29 | 50 | +3 |
| hel1631-draft-mode-burst-discard-save | direct | 22acce070 | 35 | 44 | 29 | 35 | 0 |
| hel1631-draft-mode-server-step-and-navigation | direct | 22acce070 | 63 | 44 | 29 | 62 | -1 |
| hel1632-live-output-baseline-burst-and-stale | direct | 22acce070 | 22 | 44 | 29 | 22 | +0 |
| hel1632-live-output-server-step-and-screenshots | direct | 22acce070 | 143 | 44 | 29 | 146 | +3 |
| hel1633-panel-grid-ready | direct | 9b00c2019 | 12 | 44 | 27 | 12 | +0 |
| hel1665-home-phone-stability-dark-dashboards-first | support | 5743ea184 | 232 | 44 | 33 | 250 | +18 |
| hel1685-draft-polish | direct | 22acce070 | 74 | 44 | 29 | 75 | +1 |
| hel1724-panel-stack-ready | direct | 9b00c2019 | 13 | 44 | 27 | 13 | +0 |
| hel1791-compact-counter-stack-height-editor-and-per-kind | direct | 22acce070 | 45 | 44 | 29 | 47 | +2 |
| hel1791-compact-counter-stack-height-owner-geometry-and-messages | direct | 22acce070 | 52 | 44 | 29 | 53 | +1 |
| hel2010-source-warning-spacing | direct | 8ba658017 | 118 | 44 | 12 | 127 | +9 |
| hel2029-backgrounds-color-kind | direct | 5743ea184 | 77 | 44 | 33 | 78 | +1 |
| hel2029-backgrounds-editor-share | direct | 5743ea184 | 68 | 44 | 33 | 68 | 0 |
| hel2034-add-source-spacing.desktop | support | 240cfaa84 | 49 | 44 | 3 | 62 | +13 |
| hel2034-add-source-spacing.phone | support | 240cfaa84 | 47 | 44 | 3 | 61 | +14 |
| hel2034-button-groups | direct | b6cbf00bd | 46 | 44 | 18 | 49 | +3 |
| hel2042-proposal-review-summary | direct | 7107956d3 | 138 | 41 | 28 | 145 | +7 |
| hel2043-open-page | direct | 572f9d54a | 119 | 28 | 17 | 120 | +1 |
| hel2043-output-board | direct | 4255c8995 | 20 | 28 | 25 | 20 | 0 |
| hel2043-refresh-matrix | direct | 4255c8995 | 150 | 28 | 25 | 152 | +2 |
| hel2078-folder-header-pinned | support | 5743ea184 | 139 | 44 | 33 | 155 | +16 |
| hel2078-overview-widths | direct | aa9c1eb3e | 155 | 44 | 19 | 160 | +5 |
| hel2083-image-tinted-rows | direct | 9b00c2019 | 193 | 44 | 27 | 190 | -3 |
| hel2103-gradient-error-banner | direct | 9b00c2019 | 356 | 44 | 27 | 368 | +12 |
| hel2120-text-contrast-crossfilter | direct | 22acce070 | 97 | 44 | 29 | 98 | +1 |
| hel2120-text-contrast-desktop | direct | 9b00c2019 | 126 | 44 | 27 | 129 | +3 |
| hel2181-add-source-brand-tiles | direct | 649078483 | 29 | 18 | 2 | 28 | -1 |
| hel2216-feature-flag-sheets-tile | direct | 649078483 | 9 | 6 | 2 | 10 | +1 |
| hel2225-add-source-row-cap-notice | direct | 240cfaa84 | 102 | 7 | 3 | 105 | +3 |
| hel514-google-sheets-connector-list | direct | 8969f98fe | 85 | 13 | 6 | 96 | +11 |
| hel514-google-sheets-form | direct | 8969f98fe | 84 | 13 | 6 | 94 | +10 |
| hel514-google-sheets-return | direct | 8969f98fe | 104 | 13 | 6 | 115 | +11 |
| hel527-bigquery-source | direct | 240cfaa84 | 37 | 15 | 3 | 51 | +14 |
| hel910-pipeline-to-dashboard-flow | direct | b6cbf00bd | 24 | 44 | 18 | 26 | +2 |

Across all 332: 0 unmeasured; median absolute gap 1.0 s; 2 with 15 s or more; largest
`hel1665-home-phone-stability-dark-dashboards-first` (+18 s). A gap also carries the CPU draw of the runs on each side.

## Residuals

- Weights are medians over runs on mixed CPUs and 44 runs spanning several days; they are relative sizes, not a
  wall-time forecast.
- Specs added after 211392b7a (or on unmerged branches) have no row and default to the median. None is discovered
  on this tree.
- Artifacts expire 14 days after each run, so this generation cannot be repeated later from GitHub.
