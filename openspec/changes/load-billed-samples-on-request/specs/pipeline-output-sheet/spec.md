## MODIFIED Requirements

### Requirement: Live preview reflects current unsaved config
The sheet SHALL fetch preview rows whenever the in-progress config changes, debounced, and apply
that in-progress config **client-side** over the returned rows before rendering (neither preview
endpoint applies Output config server-side). For a previously-saved Output, rows come from `POST
/api/pipelines/:id/preview?outputId=`. For an Output that has not yet been saved (no `outputId`
exists yet — `previewOutputs` requires a persisted Output and 404s otherwise), rows come from the
existing single-step preview endpoint, `GET /api/pipelines/:id/steps/:stepId/preview`, against the
Output's chosen node step.

When the node reads a source that is billed per read, the rows SHALL come from the loaded sample evaluated in the browser,
no preview request SHALL be sent, and without a loaded sample the pane SHALL offer to load it (see `billed-source-reads`).

#### Scenario: Preview updates after changing chart type (saved Output)
- **WHEN** a user changes the chart type in the sheet for a previously-saved Output
- **THEN** the sheet fetches rows from `POST /api/pipelines/:id/preview?outputId=`, applies the new
  chart type client-side, and the live preview re-renders without requiring a save

#### Scenario: New, not-yet-saved Output previews via the step endpoint
- **WHEN** a user is composing a brand-new Output in the sheet that has never been saved
- **THEN** the sheet fetches rows from `GET /api/pipelines/:id/steps/:stepId/preview` for the
  chosen node step, applies the in-progress config client-side, and renders a live preview
