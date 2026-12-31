## Evaluation Report — EVAL_CYCLES=1 (evaluation-3.md)

Reviewed `f6900d65391689ac6c92be8da7f9cf0812efd506` against main `54ae81e3b`, with most weight on the changes since `66c2b4447`.
Not a finding, as instructed: whether live runs should store the copies of "Keep each run's rows".

### Phase 1: Spec Review — FAIL

Issues:
- The pipeline's own page does not count as watching, though the spec and design D10 say it does (change request 4).

The rest is there: tasks 1 to 6 are done, D14, D16 and D17 are as designed, and the constraints that still apply are honoured.
- *Merge of main.* `live` is on both the direct and the joint Output read, and the moved helpers (`outputRefreshDelivered.ts`) are the same code as on main.
- *New texts.* I compared "New texts on screen" with the code line by line: they match. The live hints and the slowed notice also match on screen.

### Phase 2: Code Review — PASS

Issues: none that block.

| Gate | Result | Source |
|---|---|---|
| `sbt testFull` | 17,135 passed, 0 failed, 27 cancelled | reused `backend-full` (executor, this commit, same code key); log read |
| frontend jest: pipelines, panels, dashboards, audit, session | 8,793 passed | run by me |
| helio-mcp `scheduleTools` | 25 passed | run by me |
| lint, format, typecheck, frontend build, schemas, scala-quality, test-rules, tokens, openspec | pass | run by me through `gate-run.sh` |

**D14, changed rows only**
- The version row is taken `FOR UPDATE` before anything else, and later statements see what the writer before committed. So two writers follow each other, for step and root nodes.
- The stored text is compared, so `1.0` replaces `1`. The version rises only when a row was changed, added or removed, in the same transaction, so a filtered read cannot be stale.
- Runs and backfills share this one write. The specs cover each case for both node kinds. The two-writer and `1.0` cases are guards, and `guard-changed-rows.txt` shows a planted fault turning guards red.
- On the lane database `helio_privileged` has `UPDATE` on `node_snapshots`, and the fill factor is 45.

**D17, 1 MB**
- I suspected that rows of a removed Output would count for ever, so that the advice "run the pipeline once" could not work. Tried on the running app, it works: two Outputs of 0.6 MB
  are `409` ("saves 1.3 MB"). After deleting one Output, or the step it is on, and one run, `5s` is accepted. The trigger from V174 removes those rows.

### Phase 3: UI Review — FAIL

Board: 4 live pipelines at 5 s (metric, bar chart, tables of 60 and 500 rows, and one table whose rows never change) and one at 30 minutes. Owner in both themes at
1280 and 390 px, viewer in dark at both sizes.

Issues:
1. **The badge destroys the title of a narrow card.** On a two-column card (145 px at 1280 px) "Total viewers" is one letter per line, 218 px tall, and runs over the number.
   Without the badge the same title takes two lines (36 px) and the number is clear. Both themes.
2. **Every live card flickers, once per run.** This is the busy state the executor saw. With the mouse elsewhere, the refresh spinner, the fullscreen button and the menu fade in and
   out again on every live card, for 0.13 to 0.5 s every 5 s. The table whose rows never change does it too. "Load more" turns into a spinner with "Loading..." at the same time, also at 390 px.
   Keyboard focus on a card's refresh button is lost at the next run, because the button is disabled.
3. **"Load more" is undone by the next run.** On the 500-row table I loaded 400 rows and scrolled to the end. After 4 s the table was back to 200 rows and the scroll position had
   jumped. Nobody can read past row 200 of a live table, although 1,000 rows are allowed.

The mechanisms behind 2 and 3 are on main already. This change makes them happen every 5 seconds instead of now and then.

What works:
- No sideways scroll on dashboards or the pipeline page. No page errors on the dashboard. Charts and tables keep their size and content through a run, with no blank or skeleton state.
- Badges for owner and viewer. A schedule turned on elsewhere shows its badge on an open card after 57 s, as `changed-files.md` says.
- The owner's and the viewer's open dashboard count as watching. The public page does not, and shows no badge and no `live` in any of its 27 answers (1280 and 390 px).

Evidence (`/home/matt/Development/helio/.concertino/runs/HEL-2258/evidence/openspec/changes/seconds-level-pipeline-schedules/evidence/`):
`eval3-flicker-pair.png` (just before and during a run), `eval3-narrow-with-dark.png`, `eval3-narrow-without-dark.png`.

### Overall: FAIL

### Change Requests

1. **Keep the title readable on a narrow card.** `frontend/src/features/panels/ui/PanelLiveBadge.css:7-16`: the flex row with `min-width: 0` and `overflow-wrap: anywhere` lets the title
   shrink to 0 px beside the badge and the three header buttons. Title size (width x height) with and without the badge: 145 px card 0x218 and 3x36; 170 px 4x218 and 28x36; 200 px 34x55 and 58x36.
   A person can make any card two columns wide (`minW` 2 in `panelGridConfig.ts`), so this is a normal size.
   Fix: on a compact card, take the badge out of the title's row (for example place the dot so it uses no title width), and do not break words letter by letter.
   Done when a two-column metric card at 1280 px shows its title and number as it does without the badge, in both themes. A check in a real browser is needed; jest has no layout.

2. **No visible busy state for a refresh nobody asked for.** `PanelCardHeader.tsx:186-200` swaps in the spinner and disables the button for every refresh, and
   `grid/PanelGrid.cardChrome.css:207-215` shows the controls whenever something in them is `:disabled`. `TableRenderer.tsx` does the same to "Load more" (two places).
   Fix: show the spinner and disable these buttons only when a person pressed Refresh or "Load more" (or pulled to refresh). A run's own refresh changes the rows and nothing else.
   Check `grid/story/StoryMemberBody.tsx:93-102`, which has the same spinner.
   Test: a refresh from a run leaves the button enabled with its icon and "Load more" unchanged; a press still shows the spinner.

3. **Keep the loaded rows through a run.** `usePanelData.ts:217-236` refreshes page 0 with 200 rows, and `panelsPageCases.ts` then replaces all loaded rows.
   Fix: refresh as many rows as were loaded, and keep the scroll position.
   Test: load a second page, let a run arrive, and the table still has both pages with the new values.
   I did not check whether the joint read may return more than 200 rows per panel. If that makes this a larger change, take it to the driver as a question instead of leaving it out silently.

4. **Make the watching rule and the code agree.** `specs/live-pipeline-schedules/spec.md:119` and `design.md` D10 (also line 238) say an open pipeline page counts as watching. It opens no event stream unless
   a run was started from it, and does not read `runs/latest`. With the page open alone for 45 s, the pipeline was never stamped as watched.
   Fix, cheapest: correct the spec and the design to say dashboards. Decision 4 and the dialog ("If nobody has had its dashboard open for 5 minutes") already say that.
   Or make the page count, with a test.

### Non-blocking Suggestions

- Main's older "Next run" and list texts show minutes only, so on a 5-second schedule they are always the current minute.
- `LiveScheduleInfo.tsx` decides "too fast" with the built-in 5 seconds while the hint above it uses the server's value. They are equal today.

Clean-up: my servers are stopped and the 8 accounts I created are deleted with their rows (1 user, 0 pipelines, 0 schedules left, as before). I kept their ids in the lane scratch
(`eval3/created-users.txt`), not in the fixtures ledger. Full backend suites run by me: none.
