# ui-spacing-consistency Specification

## Purpose
Shaded rows, labels and button groups keep DESIGN.md spacing from their neighbours: steps-list lanes clear their lines, buttons in one group share one height, and the add-source modal follows one spacing rule.

## Requirements

### Requirement: Steps-list shaded rows and lane labels clear every ancestor lane line

On the pipeline steps list, a branch lane's label and every shaded row inside it (selected or hovered) SHALL start at
least `--space-2` (8 px) to the right of the right edge of every ancestor lane's drawn line, at every branch depth, in
both themes, at desktop and phone widths. A lane label SHALL keep at least `--space-1` (4 px) between its bottom edge
and the top edge of the first shaded row below it.

#### Scenario: Selected step in a first-level branch

- **WHEN** a step inside a branch lane ("Lane 1 · from 1 ...") is selected
- **THEN** the selected row's left edge is at least 8 px right of the parent lane line's right edge
- **AND** the lane label's left edge is at least 8 px right of that line

#### Scenario: Selected step in a nested branch

- **WHEN** a step inside a branch of a branch (depth 2 or deeper) is selected
- **THEN** its shaded row's left edge is at least 8 px right of every ancestor lane line

### Requirement: Buttons in one group share one height

Every button in one action row or button group named in this change SHALL render at the same height, from a DESIGN.md
control-height token, and adjacent buttons in one row SHALL be separated by one `--space-*` gap. The named groups are:
the dataset source's editing controls on the source detail panel ("Save schema" in the Schema section and every button
of the Rows section toolbar: "Add row", "Refresh", Prev, Next), all at `--control-md`; the SQL form's Infer / Test /
Create row; and the add-source modal's action row.

#### Scenario: Dataset schema save and rows toolbar

- **WHEN** the source detail panel shows a dataset source with "Save schema" and the Rows toolbar with its pager
- **THEN** "Save schema", "Add row", "Refresh", Prev and Next all have equal `getBoundingClientRect().height`
- **AND** every horizontal gap between adjacent toolbar buttons is the same `--space-*` value

### Requirement: Panel header icon buttons share one size

On a panel card header, the refresh button, the fullscreen button, the actions-menu trigger and the drag handle SHALL
render as one identical box: equal width and height, equal computed `border-radius`, and equal computed border width
and border colour on every side, in view and edit mode, in both themes, at desktop width and at 768 px or narrower.

#### Scenario: Output panel in edit mode at desktop width

- **WHEN** an Output-bound panel is shown in edit mode with refresh, fullscreen, menu and drag handle visible
- **THEN** all four controls have equal width, height, `border-radius`, border widths and border colours

#### Scenario: Output panel at 768 px or narrower

- **WHEN** the same panel is shown at a viewport 768 px wide or narrower
- **THEN** every header control that renders has equal width, height, `border-radius`, border widths and border colours
  (measured: the phone card renders no header controls at this width, so the set is empty)

### Requirement: The add-source modal follows one spacing rule

In the add-source modal, for every source type (SQL included), the gap between a field and the next field's label, the
gap between a label and its own field, and the gap between helper text and the controls it introduces SHALL each use
one DESIGN.md `--space-*` token consistently, with no gap of 0 px between stacked fields. The SQL form's split
action row (Infer / Test on the left, Create on the right) SHALL align its outer buttons with the left and right edges
of the form's fields; the other forms' right-aligned Cancel / Create footers SHALL end at the fields' right edge. The dataset field table's action column
SHALL be vertically centred on its row's inputs.

#### Scenario: SQL tab fields

- **WHEN** the SQL source type is chosen in the add-source modal
- **THEN** no two stacked fields are 0 px apart, and the read-only role note is separated from the "Query" label by the
  same field gap as every other field
- **AND** the TLS warning (when shown) sits 8 px below the TLS toggle and 8 px above the role note, and with the warning
  hidden the role note sits 8 px below the TLS toggle

#### Scenario: Labels under a field

- **WHEN** the modal shows "Source name", "Source type" or "Ingestion method" under another control
- **THEN** the label's top edge sits the modal's field gap below the bottom edge of the control above it
