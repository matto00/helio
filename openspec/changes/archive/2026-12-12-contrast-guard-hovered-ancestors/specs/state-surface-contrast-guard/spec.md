## ADDED Requirements

### Requirement: A state is evaluated against the backdrop painted while that state is applied
For a hover state, the check SHALL resolve an element's backdrop while the pointer is over the element, so that every
ancestor that is hovered whenever the element is hovered (a row or card with its own hover background) contributes its
hovered appearance to the backdrop. The check SHALL NOT evaluate a hover state against a backdrop read while the
element and its ancestors were at rest. A focus state SHALL be evaluated against a backdrop read at the same point,
while focus is applied, with ancestors in whatever state the focus forcing produces; ancestor `:focus-within` styling is
not measured.

A hovered element always sits inside its hovered ancestors. Comparing its hover against the resting ancestor measures
a surface the user never sees at that moment, so a hover identical to its hovered row passes although it is invisible.

#### Scenario: A hover identical to its hovered row fails
- **WHEN** an element's hover background equals the hover background of an ancestor row that is hovered whenever the
  element is hovered
- **THEN** the check fails and names that element

#### Scenario: A hover that differs from its hovered row still passes
- **WHEN** an element's hover background differs from its hovered ancestor's background by at least the threshold
- **THEN** the check passes that element

#### Scenario: The hovered-ancestor case is proven failable on every run
- **WHEN** the check is altered to read the backdrop with the element and its ancestors at rest
- **THEN** an automated fixture test that runs in CI fails, naming the element whose hover matches its hovered row
