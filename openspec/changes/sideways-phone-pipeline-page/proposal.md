## Why

On a phone held sideways the pipeline page has no height left for its list. With an unsaved draft and the "This pipeline changed"
notice, the run buttons are pushed partly behind the navigation, and no step row can be seen whole.

## What Changes

- On a phone held sideways (landscape, at most 768px wide and 480px high), the pipeline page's header, notice, tabs and list scroll
  together above the run buttons. Today only the list scrolls. The notice stays at the top of that area while it scrolls.
- Upright phones and the desktop layout do not change. The run buttons do not change.
- One browser test at 667x375 with a draft and the notice.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `pipeline-detail-mobile-layout`: adds how the page scrolls on a phone held sideways.

## Impact

`frontend/src/features/pipelines/ui/mobile/PipelineMobileLayout.tsx`, `PipelineMobile.layout.css`, the table scroller inventory in
`frontend/src/shared/ui/`, one browser spec, one sentence in `DESIGN.md`. No API, schema or backend change.
