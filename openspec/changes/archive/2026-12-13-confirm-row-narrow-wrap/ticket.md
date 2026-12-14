# HEL-2054: Confirm row at 390 px: button labels wrap onto three lines

## Description

At 390 px, the inline confirm row squeezes its two buttons until each label wraps onto three lines. The row is the
shared `ConfirmInline` component. This was seen on the source detail panel: there the settings form's Save/Cancel row is
replaced by "Save and re-read" / "Back to editing" when a save would re-read the source. The row grows to about 55 px
tall. It does not overflow sideways.

The component is shared, so other screens that use it may show the same wrapping. These include the pipelines page,
connectors, the sources page, dataset row and schema editors, dashboard sharing, API tokens, agent memory and removed
panels.

This was already on main and was not caused by HEL-2010.

## Acceptance criteria

- [ ] At 390 px, the confirm row's button labels stay on one line, or wrap in a deliberate, readable way (for example,
      the buttons stack under the prompt text).
- [ ] Every screen that uses the confirm row is checked at 390 px, and none regresses at desktop width.
- [ ] Checked in the running app in light and dark themes, at desktop and 390 px, against DESIGN.md.

## Agent notes (from the ticket)

- Component: `frontend/src/shared/ui/ConfirmInline.tsx` / `ConfirmInline.css`. Reported caller:
  `frontend/src/features/sources/ui/EditSourceSettings.tsx` ("Save and re-read" / "Back to editing").
- Callers re-enumerated from the tree at dfe26be63 (premise validation): ConnectorRow (was ConnectorsPage),
  DashboardShareDialog, RemovedPanelStackItem, PipelinesPage, UpsertSourceConfig, AgentMemoryList, ApiTokensSection,
  DatasetRowGrid, DatasetSchemaEditor, EditSourceSettings, EmptySchemaAffordance, SourcesPage (12).
- `e2e/hel2010-source-warning-spacing.spec.ts` asserts a 12 px gap between this row and the warning below it, at 390 px
  too. Re-run it after the change.
- Not HEL-2050 (add-source SQL tab field spacing) or HEL-2051 (/sources list badge and headers at 390 px).
- Button label wording is out of scope.
