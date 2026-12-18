## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD: c03b4a9b45d775bd9560ae3eeb381478abd60c85. The review base was resolved live with `resolve-review-base.sh` (main, origin): aa9c1eb3ea3ca2ccd78060cbf6c4f3a084256e91. The worktree was clean.

### What I verified (with evidence)

**Diff.** I read the whole non-binary diff:
- `scripts/landing-captures/{capture.mjs,run.mjs,lib/shell.mjs,steps/build-replicas.mjs,README.md}`
- `landing.nav.css`: the only product change is `.hot { z-index: 3 }`.
- `rects.json`
- the two new e2e specs and `e2e/support/hel1591LandingInk.ts`

The fixture JSON is untouched. The news summary is retitled only through a third pick element in `build-replicas.mjs`. No file is near 400 lines.

**AC1: v3 shell in both themes, from the pipeline.** I looked at these myself: uc-launch-light, uc-news-dark, uc-helio-dark and uc-fantasy-light.
- Each shows the 56px rail, the context list (at its 200px minimum), the six-tab strip with the right active tab, the meta row and flat v3 panels.
- No panel shows hover controls, there is no banner and there is no story block.
- I compared them with main's pre-v3 uc-helio-dark, which has the top bar, the sidebar and carded panels. The change is real.
- The red-tinted rows in Building Helio's table were present before too. They are a conditional-format rule, not an error state.
- `evidence/capture-run.txt` holds the shell probe: 1088px at the default width, 1136px at 200px, so option 2 was chosen through `PATCH /api/users/me/preferences`. It also shows the tab strip primed and twelve identical measured sets in light and dark, equal to `rects.json`.
- Honesty: the pipeline hides nothing with CSS. It does three things to reach the state it captures:
  - It dismisses the unverified-user banner with the banner's own button. A verified user never sees the banner.
  - It narrows the context list through the app's own preference.
  - It parks the pointer off the board.
  
  The only injected CSS is the news-photo blur, which predates this ticket. `helio.storyPanels` is no longer set anywhere in the diff.

**AC2: rectangles match, and clicking outlines each panel.**
- I ran `hel1591-landing-rects`, `hel1591-landing-hotspots` and `hel1562-landing-page` myself on the lane servers (helio_hel1591, ports 7023/9930), with 2 workers: **54 passed**, exit 0. Evidence: /home/matt/Development/helio/.concertino/runs/HEL-1591/evidence/.concertino/scratch/HEL-1591/skeptic-final/e2e-green.txt
- The pixel check can fail. I ran two mutations of my own, which are not among the executor's or the evaluator's:
  - Rectangle 1 moved down 30: **12/12 fail**, assertion 4. Evidence: /home/matt/Development/helio/.concertino/runs/HEL-1591/evidence/.concertino/scratch/HEL-1591/skeptic-final/m-down30.txt
  - Rectangle 3 trimmed by 50 on its left: **12/12 fail**, assertion 4. Evidence: /home/matt/Development/helio/.concertino/runs/HEL-1591/evidence/.concertino/scratch/HEL-1591/skeptic-final/m-trimleft50.txt
- The check reads the committed JPEGs from disk, and its scan region is a fixed box, not one derived from `rects.json`. That satisfies C1.
- The hotspot guard (C2) uses a real `click()` and an `elementFromPoint` identity check. Its committed red output (`evidence/red-hotspots-real-click-unfixed-css.txt`) shows 18/18 failing with "hotspot 1 is hit-testable". It was committed in 7c25f30ee, where `.hot` has no z-index; the fix came later in 3f47ead6d.
- Live check on 7023 at 1280 wide: `elementFromPoint` returned the `.hot` at its centre. A real click opened the hint and outlined the Daily signups panel exactly. Screenshot: /home/matt/Development/helio/.concertino/runs/HEL-1591/evidence/.concertino/scratch/HEL-1591/skeptic-final/live-reel-hot2-light.png
- In the build section, the four veils sit on the new launch capture. Screenshot: /home/matt/Development/helio/.concertino/runs/HEL-1591/evidence/.concertino/scratch/HEL-1591/skeptic-final/live-build-veils-light.png

**AC3: OG image.** `og.jpg` is 1200x630 and cut from the new uc-launch-light by the unchanged `writeOgImage` centre crop. I viewed it next to main's og.jpg.

**Is the crop sensible?** Yes, and it is no worse than before.
- It shows four legible panels, the tab strip and the orange Add panel.
- Its edges slice the rail icons on the left, and the search chip and kebab on the right.
- Main's old OG also sliced text ("ashboards", "uilding Helio").
- It loses the "Helio" wordmark the old top bar gave. See the notes below.

**Mtime claims.** The evaluator states that its mtime ordering does not authenticate content. I do not rely on mtimes: the content-level corroboration is that the pixel check passes on these bytes and fails under mutation, and that the twelve logged measurements equal `rects.json`.

**Design judgment.** The landing CSS is unchanged apart from the z-index. The captures show the real app's tokens in both themes; the dark canvas is near-black, as v3 specifies. The reel and build frames sit well on the page. I found nothing an experienced eye would reject.

**Housekeeping.** I stopped the servers with stop-servers.sh (`STOPPED ports=7023,9930`), and `ss` shows both ports free.

### Verdict: CONFIRM

### Non-blocking notes
- The comments in the new test code have drifted from the code. Fixing them would be a cheap, no-behaviour-change round if wanted:
  - The `e2e/hel1591-landing-rects.spec.ts` header says the board area is "the rectangles' bounding box, grown by `margin` CSS px". It is actually the fixed `BOARD_REGION` box.
  - `e2e/support/hel1591LandingInk.ts` says "the first 32x32 device-pixel block", but `GUTTER = 16`.
- `scripts/landing-captures/README.md` gives the 25-minute run time twice (line 13 and the last line).
- The pixel check's documented blind spots remain: a left shift, a shift under 30px and an over-large rectangle. The capture run's DOM measurement covers them.
- Follow-up candidate (cosmetic): the OG crop could be anchored left, or a brand overlay added, so the card keeps the logo and does not slice the rail.
