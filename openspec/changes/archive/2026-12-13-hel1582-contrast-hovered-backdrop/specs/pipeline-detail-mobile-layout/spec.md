## ADDED Requirements

### Requirement: Phone state contrast is measured against the backdrop painted during the state
The phone pipeline page's hover, focus and pressed contrast checks SHALL resolve each control's backdrop while that
state is applied, with the real pointer over the control for hover, so every ancestor hovered whenever the control is
hovered contributes its hovered appearance. A state SHALL NOT be evaluated against a backdrop read while the control and
its ancestors were at rest. A state whose background changed and whose backdrop cannot be resolved SHALL fail the check
naming the control, never pass.

#### Scenario: A hover identical to its hovered row fails
- **WHEN** a step row's hover surface is made equal to its select button's hover surface on the phone pipeline page
- **THEN** the phone state-contrast check reports the step row's hover as failing

#### Scenario: Reading the backdrop at rest is detected
- **WHEN** the check is altered to read the backdrop before the state is applied
- **THEN** the hovered-ancestor case of the phone state-contrast e2e test fails
