## MODIFIED Requirements

### Requirement: A refused save names steps by label
When Save & run is refused with a validation message that names steps or Outputs, the draft notice SHALL show by its
label every step the page knows (a step of the draft, or a saved step the draft removed) and by its name every Output
the page knows (an Output of the draft, created or existing, by its draft name, or a saved Output, such as one the
draft deleted). It SHALL NOT show any such step's or Output's id, quoted or not. The notice's prefix SHALL name the
step or Output the message names first, never one named later in the message, such as a lane target or an Output a
reads list names: it SHALL read `Couldn't save step "<label>": ` when that subject is a step and
`Couldn't save Output "<name>": ` when it is an Output. An id the page holds nowhere (a step the draft created and
then deleted) MAY be shown as is. The draft SHALL be kept, as before.

#### Scenario: Lane-cycle refusal
- **WHEN** Save & run is refused because step "Sort rows" has a lane reference to step "Limit" that would be its
  descendant, and "Limit" comes before "Sort rows" on the page
- **THEN** the notice reads `Couldn't save step "Sort rows": ` followed by the message, with both steps shown by
  label
- **THEN** no step id appears in the notice, and the draft is still present

#### Scenario: A step created in the draft
- **WHEN** the refused message names a step the draft created, by its client id
- **THEN** the notice shows that step's label, not its client id

#### Scenario: Lane target removed in the draft
- **WHEN** a draft deletes a step that another step's lane reference names, and Save & run is refused because that
  lane reference names a step that is not in the draft
- **THEN** the notice names the referencing step by label in its prefix and names the removed target by its saved
  label, with no step id shown

#### Scenario: Created insight Output refused
- **WHEN** Save & run is refused because a created insight Output "Weekly summary" reads saved Output "Revenue",
  which the same draft deletes
- **THEN** the notice begins `Couldn't save Output "Weekly summary": ` and shows "Revenue" by name
- **THEN** neither Output's id or client id appears in the notice, and the draft is still present

#### Scenario: Existing insight Output reads another insight
- **WHEN** Save & run is refused because existing insight Output "Weekly summary" reads existing insight Output
  "Daily summary"
- **THEN** the notice begins `Couldn't save Output "Weekly summary": ` and names both Outputs by name, with neither
  Output's id shown

#### Scenario: Output refusal whose message names a step
- **WHEN** Save & run is refused with a message whose first named entity is a step (for example an Output's node
  naming a step by id)
- **THEN** the prefix reads `Couldn't save step "<label>": `
