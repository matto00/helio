## MODIFIED Requirements

### Requirement: A refused save names steps by label
When Save & run is refused with a validation message that names steps or Outputs, the draft notice SHALL show by its
label every step the page knows (a step of the draft, or a saved step the draft removed) and by its name every Output
the page knows (an Output of the draft, created or existing, by its draft name, or a saved Output, such as one the
draft deleted). It SHALL NOT show any such step's or Output's id, quoted or not. The notice's subject is the step or
Output the message names first, never one named later in the message, such as a lane target or an Output a reads list
names. The notice SHALL name its subject once, never twice: when the message opens with its subject followed by a
colon (`Step "<label>": …`, `Output "<name>": …`), the notice SHALL read `Couldn't save step "<label>": ` or
`Couldn't save Output "<name>": ` followed by the rest of the message, without the message's own leading subject;
otherwise (the message opens with its subject as the subject of a sentence, such as `Step "<label>" has …`, or names
its subject later in the message) the notice SHALL read `Couldn't save: ` followed by the whole message, which names
the subject. The message SHALL end in exactly one sentence
terminator before ` Your draft is still here.`: a `.` is added only when the message does not already end in one. An
id the page holds nowhere (a step the draft created and then deleted) MAY be shown as is. The draft SHALL be kept, as
before.

#### Scenario: Lane-cycle refusal
- **WHEN** Save & run is refused because step "Sort rows" has a lane reference to step "Limit" that would be its
  descendant, and "Limit" comes before "Sort rows" on the page
- **THEN** the notice reads `Couldn't save: Step "Sort rows" has a lane reference to "Limit", which would be its
  descendant. Your draft is still here.`, naming "Sort rows" once
- **THEN** no step id appears in the notice, and the draft is still present

#### Scenario: A step created in the draft
- **WHEN** the refused message names a step the draft created, by its client id
- **THEN** the notice shows that step's label, not its client id

#### Scenario: Lane target removed in the draft
- **WHEN** a draft deletes a step that another step's lane reference names, and Save & run is refused because that
  lane reference names a step that is not in the draft
- **THEN** the notice names the referencing step by label once and names the removed target by its saved label, with
  no step id shown

#### Scenario: Colon-form step refusal
- **WHEN** Save & run is refused with a message of the form `Step '<id>': <rest>` for step "Filter rows"
- **THEN** the notice reads `Couldn't save step "Filter rows": <rest>` with "Filter rows" named once

#### Scenario: Created insight Output refused
- **WHEN** Save & run is refused because a created insight Output "Weekly summary" reads saved Output "Revenue",
  which the same draft deletes
- **THEN** the notice reads `Couldn't save Output "Weekly summary": reads.outputs must name other non-insight
  Outputs: "Revenue". Your draft is still here.`, naming "Weekly summary" once
- **THEN** neither Output's id or client id appears in the notice, and the draft is still present

#### Scenario: Existing insight Output reads another insight
- **WHEN** Save & run is refused because existing insight Output "Weekly summary" reads existing insight Output
  "Daily summary"
- **THEN** the notice begins `Couldn't save Output "Weekly summary": `, names "Weekly summary" once, and names both
  Outputs by name, with neither Output's id shown

#### Scenario: Output refusal whose message names a step
- **WHEN** Save & run is refused with a message whose first named entity is a step (for example an Output's node
  naming a step by id)
- **THEN** the notice reads `Couldn't save: ` followed by the whole message, for example `Couldn't save: outputs[0]:
  nodeStepId "Sort rows" is not a step of the draft. Your draft is still here.`, naming "Sort rows" once

#### Scenario: Message with no terminator
- **WHEN** the refused message ends without a sentence terminator
- **THEN** the notice adds one `.` before ` Your draft is still here.`

#### Scenario: Message that already ends a sentence
- **WHEN** the refused message already ends in `.`, or in another terminator such as `?` or `!`
- **THEN** the notice adds no further terminator, so none is doubled

#### Scenario: Message ending in a quoted name that ends in a terminator
- **WHEN** the refused message ends with a quoted name whose last character is a terminator, such as `"Why?"`
- **THEN** the notice adds no further terminator before ` Your draft is still here.`
