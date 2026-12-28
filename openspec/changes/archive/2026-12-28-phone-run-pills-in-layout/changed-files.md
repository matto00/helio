- `frontend/src/features/pipelines/ui/mobile/PipelineMobile.rows.css` — D1/D6: the action bar is the page column's last item, a wrapping end-aligned row
- `frontend/src/features/pipelines/ui/mobile/PipelineMobile.layout.css` — body padding is the plain gutter; status strip spacing inside the body; comments
- `frontend/src/features/pipelines/ui/mobile/PipelineMobileLayout.tsx` — D5: status strip is the tab body's first child, outside the tab conditionals
- `frontend/src/features/pipelines/ui/mobile/MobilePipelineActions.tsx` — D2: measured-height plumbing removed
- `scripts/check-tokens.mjs` — D2: allowlist entry for the removed custom property
- `frontend/src/features/pipelines/ui/mobile/PipelineMobileLayout.floatingRun.test.tsx` — height-publishing case replaced by a strip placement case
- `frontend/src/features/pipelines/ui/mobile/PipelineMobileLayout.viewerRunControls.test.tsx` — property assertion removed
- `frontend/src/features/pipelines/ui/mobile/PipelineMobileLayout.test.tsx` — header comment
- `frontend/src/features/pipelines/ui/PipelineDetailPage.tsx` — comment
- `DESIGN.md` — phone pipeline entry rewritten for the in-layout bar
- `helio-mcp/src/tools/read.ts`, `helio-mcp/src/tools/outputs.ts` — D4: name Snowflake as billed per read
- `e2e/hel2288-billed-samples-on-request.spec.ts` — D3: 320px overlap walk in the existing 390px test
- `e2e/support/hel2288.ts` — `walkOffersUnderPills`
- `e2e/hel1582-mobile-pipeline-fit-and-touch-fit-and-sheet.spec.ts` — clearance mutation replaced (bar absolute again); comments
- `e2e/hel1685-draft-polish.spec.ts`, `e2e/support/hel1582Phone/floor.ts` — wording only
- `frontend/src/features/pipelines/ui/PipelineDetailPage*.test.tsx` (header comments and one title) and
  `e2e/hel1582-mobile-pipeline-fit-and-touch-touch-floor-and-states.spec.ts` — "floating" wording removed (`fc632e992`)

## Root cause (systematic-debugging)

- Root cause: the action bar was `position: absolute` over the scrolling tab body; only the end of the scroll was cleared.
- Probe: rectangle walk in the running app (`evidence/reproduction-today.txt`) and the new check on the unchanged page.
- Probe output: `evidence/red-on-today.txt` (Preview 114, Steps 10 overlaps); green in `evidence/green.txt`.
