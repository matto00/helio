# HEL-2097 red probe (task 1.1)

Run against unchanged code (HEAD 66f1049f2) in the running app, lane DB, dev 7529.

## Reachable picker surfaces at 390 px (D0)

`e2e/hel2097-move-picker-sheet.spec.ts` "the list surfaces that carry a picker are not rendered at 390 px" is green on
unchanged code: `/dashboards`, `/sources` and `/pipelines` at 390 px have no `region "dashboards" | "sources" |
"pipelines"` list. Only the three overview tables (sources, pipelines, connectors) can open the picker at 390 px.

## 390 px geometry today (hel2078-move-picker-pinned, light and dark, identical)

Inside the pinned table row, scroller 24..366: Raw x=40-44 w=44 h=44, Finance w=63, Q1 w=44, Unfiled w=57, Cancel w=52,
all h=44 (HEL-2078 D11 painted boxes). It opens under the item's row inside `.folder-table__pin`, no dialog, and the
group's title is the generic "Move to": the item is not named.

## 1280 px baseline (picker box relative to its row: dx, dy, w, h)

sources table [8,9,912,56]; pipelines table [12,1,904,56]; connectors table [12,1,1152,56]; dashboards list [0,36,223,84];
sources list [0,38,223,84]; pipelines list [0,38,223,84]. Identical in light and dark. No dialog on any surface. The
dashboards list's group is named "Move to" (not item-naming).

## Deep link and no-folder numbers

GET /api/pipelines on a cold deep link: 1 request at 390 and 1280 (no defect to fix). No-folder tables at 375 / 390:
sources = wrapper width (327 / 342), pipelines 700, connectors 880.
