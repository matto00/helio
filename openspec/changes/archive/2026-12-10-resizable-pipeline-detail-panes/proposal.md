## Why

The desktop pipeline detail page (`PipelineSpineLayout`) has fixed pane sizes: the steps list, the step editor and its
row preview, and the live Output pane cannot be sized to what the user is looking at, a chart cannot be made larger, and
tall content can make the page scroll instead of its own pane (HEL-2033).

## What Changes

- The steps list, the live Output pane (three-column layout) and the opened Output section (narrow-desktop disclosure
  layout) get a drag handle; the step editor and the step row preview get a handle between them.
- Every handle is a WAI-ARIA window splitter: keyboard-operable (arrow keys, Shift for a larger step, Home/End), an
  accessible label, `aria-valuenow/min/max`, and a double-click that resets the pane to its default size.
- Each pane has a minimum and a maximum; maxima depend on the live page size, so a window resize clamps the applied
  size back into range and no pane can push another off screen.
- Sizes persist per user in localStorage (one set for every pipeline).
- At desktop widths the page fits the viewport: the outer container never scrolls; tall content scrolls in its pane.
- A drag paints sizes directly (CSS variables) and commits once on release: no editor re-render per pointer move. The
  Output chart resizes live while its handle is dragged.
- Phone widths keep the stacked `PipelineMobileLayout` with no handles.

## Non-goals

- Server-side persistence of pane sizes (localStorage only, as the ticket allows).
- Refactoring the context list's `ContextListSeparator` onto the new primitive.
- Collapsing panes; changing the phone layout; changing the 960px three-column threshold.

## Capabilities

### New Capabilities
- `pipeline-detail-resizable-panes`: resizable, persisted, viewport-fitting panes on the desktop pipeline detail page.

### Modified Capabilities

(none)

## Impact

- Frontend only: `frontend/src/features/pipelines/ui/spine/` (layout, CSS), a new shared splitter primitive in
  `frontend/src/shared/ui/`, a pane-size hook, DESIGN.md (pipeline page pane sizes), new jest tests and an e2e spec.
- No API, schema, migration or dependency change.
