# panel-title-display-fallback Specification

## Purpose
How the web client names a panel whose stored title is blank, so no label, heading or accessible name comes out empty.

## Requirements

### Requirement: Blank panel titles display a fallback name

Every label, aria-label, tooltip, visible heading and announcement the web client builds from a panel's title SHALL
use the panel's title trimmed, or `"Untitled panel"` when the trimmed title is empty, through one shared helper.
Editable title inputs SHALL keep the raw stored value.

#### Scenario: Actions button of a blank-titled panel

- **WHEN** a dashboard panel whose stored title is `""` or whitespace-only renders in the grid
- **THEN** its actions button is named `"Untitled panel panel actions"` and its heading reads `"Untitled panel"`,
  never `" panel actions"` or an empty heading

#### Scenario: Titled panel is unchanged

- **WHEN** a panel titled `"Revenue"` renders
- **THEN** every label reads exactly as before (for example `"Revenue panel actions"`)
