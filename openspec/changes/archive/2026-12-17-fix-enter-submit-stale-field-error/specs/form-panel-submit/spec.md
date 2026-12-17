## MODIFIED Requirements

### Requirement: A successful submit resets the form unless configured not to

After a `201` response the form SHALL return every field to its initial state (prefill or empty) unless
`submit.resetOnSuccess` is `false`, in which case the entered values SHALL remain. The reset form SHALL show no field
error, whether the submit was started by the submit button or by Enter inside a field, and the focus move to the
submit button that follows a success SHALL NOT mark any field as left. A field the user leaves after that SHALL show
its error under the usual rule.

#### Scenario: Default resets
- **WHEN** `submit.resetOnSuccess` is absent and a submit succeeds
- **THEN** every field is back to its initial value

#### Scenario: Opt-out keeps values
- **WHEN** `submit.resetOnSuccess` is `false` and a submit succeeds
- **THEN** every field still holds the submitted value

#### Scenario: Enter submit leaves no field error on the reset form
- **WHEN** a required `text` field is filled and the user presses Enter inside it, and the submit succeeds
- **THEN** the polite region says the row was added, focus is on the submit button, and no field shows an error

#### Scenario: A field left after the success still reports its error
- **WHEN** after a successful Enter submit the user focuses the now-empty required field and leaves it
- **THEN** that field shows its required error

#### Scenario: Enter on an invalid form adds no row
- **WHEN** the required field is empty and the user presses Enter inside the form
- **THEN** no submit request is sent, the field shows its required error, and the polite region does not say the
  row was added
