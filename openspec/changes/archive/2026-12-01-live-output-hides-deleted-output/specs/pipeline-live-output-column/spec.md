## ADDED Requirements

### Requirement: A deleted Output is never displayed

The live Output column SHALL show only Outputs that exist in the draft as it stands. Once the draft deletes an Output,
the column SHALL NOT offer that Output in its "Displayed Output" picker and SHALL NOT render it, at the next render after
the deletion and with no wait for a quiet or idle moment; the displayed Output SHALL then resolve as it does for any
missing pick (the selected step's Output, else the first Output, else the no-Output hint). A refused Save & run SHALL NOT
bring a deleted Output back into the column.

#### Scenario: Refused save after deleting a read Output
- **WHEN** a draft edits an insight Output to read saved Output X, deletes X, and Save & run is refused
- **THEN** the live Output column neither lists X in its picker nor renders X, and shows an Output that exists in the draft

#### Scenario: Deleting the displayed Output
- **WHEN** the column is displaying Output X and the draft deletes X
- **THEN** the column's next render shows another Output of the draft (or the no-Output hint when none remain), never X
