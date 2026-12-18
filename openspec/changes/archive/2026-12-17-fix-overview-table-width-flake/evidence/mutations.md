# Mutation patches (each applied temporarily, run saved by the runner, then reverted)

- `mutation-widen-712.txt`: in `frontend/src/features/pipelines/ui/PipelinesPage.css`, `.pipeline-list-table` gained
  `min-width: 712px;`. Result: expected 700, received 712 at 375 and 390 px.
- `mutation-narrow-694.txt`: the same file gained
  `.pipeline-list-table td:nth-child(6) { letter-spacing: -0.5px; }`. Result: expected 700, received 694 at both widths.
- `mutation-block-fonts.txt`: in the no-folder test of `e2e/hel2078-overview-widths.spec.ts`, before the
  `/api/pipelines` read, `await page.route(/\.woff2?(\?|$)/, (route) => route.abort());`. Result: the web-font wait fails
  ("the web font the table's cells use has loaded before any width is read", received false) at both widths. (An earlier
  wait that looked for any loaded Schibsted face passed under this mutation and then failed the width with 705; and a
  `document.fonts.check` over the whole font stack failed on a healthy run because the `... Fallback` metric faces stay
  "unloaded" by design. The final wait checks the cell's primary family.)
