# Changed files

- `frontend/src/features/pipelines/ui/mobile/PipelineMobileLayout.tsx` - wraps header, notices, tabs and body in `.mobile-scroll` (D1); header comment
- `frontend/src/features/pipelines/ui/mobile/PipelineMobile.sideways.css` - new file: the sideways-phone scroll area and the sticky, opaque notice (D1, D2)
- `frontend/src/features/pipelines/ui/mobile/PipelineMobile.css` - imports the new file after the layout file
- `frontend/src/features/pipelines/ui/mobile/PipelineMobile.layout.css` - header comment only
- `frontend/src/features/pipelines/ui/mobile/PipelineMobile.rows.css` - action bar comment only
- `frontend/src/features/pipelines/ui/mobile/MobilePipelineActions.tsx` - header comment only
- `frontend/src/shared/ui/tableScrollerInventory.ts` - lists `.mobile-scroll` (D4)
- `DESIGN.md` - one sentence on the sideways phone behaviour
- `e2e/hel1582-mobile-pipeline-fit-and-touch-fit-and-sheet.spec.ts` - the one browser test (D5)
