# Landing asset bytes (D10)

Twelve shots (`frontend/src/landing/shots/uc-*.jpg`) plus `frontend/public/landing/og.jpg`.

- Before the recapture (main at 4f6e98b31): **2547240** bytes
- After the cycle-2 recapture (retitled news summary, panels at rest): **2567360** bytes
- Delta against the original main assets: **+20120** bytes (+0.79%)
- (Cycle 1 had 2579198, +31958; the hover controls and the merged-title news board are gone from the new shots.)

# T and F (D5 step 3)

Measured from the twelve new captures over the fixed board region (CSS px x 240..1440, y 100..668) outside every
rectangle grown 4 px: 99.9th-percentile max-channel delta from the canvas colour 25 (light) and 21 (dark), largest
delta 27. T = max(24, 3 x 25) = **75**. At T = 75 no gutter 8x8 block had any pixel above T, so F = max(0.05, 0) =
**0.05**. (At T = 24 the largest gutter block fraction was 0.125, which is why the formula lifts T.)
Canvas colour: light rgb(239,236,229), dark rgb(22,21,19).

# D1 shell measurements (1440x720, grid container width, from capture-run.txt)

- context list expanded, default 248px: **1088px** (below the 1100px `md` minimum)
- context list expanded, 200px minimum: **1136px** (md)
- D2 option applied: the second (200px width, `PATCH /api/users/me/preferences`).

# Post-2026-10-13 surfaces seen in the captures (D7)

- Shown: rail, 200px context list, six-tab bar, meta row (`4 panels`, refreshed, sources), Edit layout/Share/Add panel,
  the table toolbar ("Filters") and pin icons in Building Helio, the zoom control bottom right, flat panels (HEL-2030).
  No panel shows hover or focus controls (cycle 1 showed them on the top-right panel; D7d).
- News board: the summary panel is titled "The story in brief" beside "Meta AI Models" (D7c).
- Not shown: HEL-2161 Google sign-in button (login only), HEL-1875 AI-generated notices (no AI panels),
  HEL-1026 table scrollers (the table's three rows do not overflow), HEL-2043 proposals, HEL-1715 banner (dismissed
  before every shot, asserted gone), any tab changed-dot (asserted none).
