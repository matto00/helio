# Which removed copies run nightly

Every row of `openspec/changes/archive/2026-12-28-leaner-browser-tests/ledger.md`. "nightly" means the cell is in
`HELIO_E2E_SLOW=1 npx playwright test --grep @nightly` (`evidence/nightly-test-list.txt`, 251 tests), or, for a loop
inside a test, that the named test is in that list and its loop holds the cell (`cells(usual, wide)`).

## One theme, first group

| File | Removed copy | Verdict |
| --- | --- | --- |
| hel1023 invalid states | dark pass in each of 4 tests | nightly (loop inside the 4 tests) |
| hel1028 undo/redo | every `<vp> dark` title | nightly (4) |
| hel1398 geometry | scope and containment, dark | nightly (5) |
| hel1444 widths | dark at 1504 and 1900 | nightly (2) |
| hel1579 layout and accent | `[dark]` header row | nightly (1) |
| hel1579 selection and sweep | dark pass inside the 769-1100 sweep | nightly (loop inside) |
| hel1668 header meta | dark pass in all 8 tests | nightly (8, loop inside) |
| hel1744 insight panel | `(light phone)`, `(dark desktop)` | nightly (2) |
| hel1746 ask UI | `(light phone)`, `(dark desktop)` | nightly (2) |

## One theme, second group

| File | Removed copy | Verdict |
| --- | --- | --- |
| hel1668 phone sheet, items 1, 2, 3 | dark pass at 375, 390, 768 | nightly (loop inside) |
| hel1668 schema panel copy, items 4, 6 | dark pass | nightly (loop inside) |
| hel1583 glass nav | the 12 `dark theme` titles | nightly (12; the contrast tests stay on pull requests only) |
| hel1583 mobile dashboard | the `(dark)` describe, 7 tests | nightly (7) |
| hel1573 motion primitives | 4 `dark theme` titles | nightly (4) |
| hel1584 surface matrix | 4 `/ dark` | nightly (4) |
| hel2078 folder header pinned | 10 dark titles | nightly (10) |
| hel2078 overview widths | 5 dark widths | nightly (5) |
| hel2078 desktop unchanged | 8 dark titles | nightly (8) |
| hel2107 folder header heights | `1280 dark`, `390 light`, light phone sheet | nightly (5) |
| hel1759 popover keyboard focus | desktop dark, phone light, light hidden-trigger test | nightly (8), except the three phone light editor tests: they always skipped themselves, so they never ran |
| hel1646 skeleton refresh slot | 4 dark titles | nightly (4) |
| hel2030 key numbers load | `375 light`, `1280 dark` | nightly (4) |
| hel1756 provenance popover | 3 titles | nightly (3) |
| hel2042 review summary | `390 light`, `1280 dark`, 4 kinds | nightly (8) |
| hel2043 patch card | 390 light, 1280 dark | nightly (8) |
| hel2043 dashboard card | 390 light, 1280 dark | nightly (6) |
| hel2010 warning spacing | 2 source detail titles, the other theme inside confirm-row and modal tests | nightly (6) |
| hel1875 AI disclosure | `light phone`, `dark desktop` | nightly (2) |
| hel514 sheets return | the other theme in each round trip | nightly (2, loop inside) |
| hel2097 move picker sheet | 3 dark `names the item` titles | nightly (3) |
| hel2034 add-source suite | the other theme in all 3 tests, per size | nightly (6, loop inside) |

## Dialog scroll

| Removed copy | Verdict |
| --- | --- |
| six groups and `settings`, 375 light, 390 light, 390 dark, 1280 dark | nightly (25 tests over 7 groups) |
| dashboard-dialogs 375 light, 390 light, 390 dark | not, because it never ran: no dialog of the group opens on a phone, so the test skipped itself |

## Faulty tests

Not copies (waits added). Nothing to bring back.

## Background contrast

| Removed copy | Verdict |
| --- | --- |
| hel2103 12 `error banner contrast` preset titles | not, because they were replaced by stronger cells that run on pull requests |
| hel2103 8 gradient presets, paper texture, dark flat colour, `grid-colour-only` | not, because they were replaced by the worst-case cell of each kind |
| hel2083 tinted rows, 8 `panel-list error plate` | not, because `hel2103`'s image cells assert everything they did |
| hel2083 tinted rows, 4 `cross-filter indicator plate` 390 | nightly (4) |
| hel2029 render, 10 cases at 390 | nightly (10) |
| hel2029 scrolled, 4 cases at 390 | nightly (4) |
| hel2029 pinned, 4 cases at 390 | nightly (4) |
| hel2083 readability, 2 cases at 390 | nightly (2) |
| hel2083 plates, share view 390 (white light, black dark) | nightly (2) |

## Home load and placeholder

| Removed copy | Verdict |
| --- | --- |
| hel1665 24 `Home load` rows at 605-613 | not, because they guard a sentence HEL-2030 removed |
| hel1665 every remaining dark matrix row | nightly (18). 431 is left out: it came in with HEL-2299 and never had a dark copy |
| hel1665 sentence measure, data-before-font, pinned boxes, nav guard, 8 dark copies | nightly (8) |
| hel1749 44 per-width page loads | not, because one test now walks all widths; the dark theme comes back on the fragment and geometry tests (2) |

## Phone sweeps

| Removed or moved | Verdict |
| --- | --- |
| 375 C8 sweep | nightly (1) |
| 375 MAXIMAL dark pass | nightly (1) |
| 768 C8 sweep (moved) | nightly (1); 390 and 768 MAXIMAL were already in the slow run (2) |

## Screenshot-only tests

All rows (hel2033 screenshots and frame timings, hel1632, hel2035, hel2040, hel1734, hel1579 evidence, hel1656,
hel2094, hel2077, hel2096, the renamed hel1579 title): not, because they only took pictures. Each one's assertions are
still held by the keeper the ledger names.

## Waits and flaky tests

| Removed | Verdict |
| --- | --- |
| hel1575 2 minute waits; hel1582 6 s and 8 s pauses | not, because they were waits, not checks |
| hel1582 sheet motion dark passes of Subtle and Off; dark `N fields` | nightly (loop inside the sheet test; `N fields` 2) |
| hel516 section order across 5 loads | not, because a jest test took it over |
