## ADDED Requirements

### Requirement: The UI SHALL report a partial or empty undo outcome honestly
When an undo answers with success but one or more edits come back `failed` or `notAttempted`, the UI SHALL NOT say
the change was undone. If at least one edit was `restored` or `recreated`, it SHALL say the undo was only partial,
name each change that was not undone, and say the rest were undone. If no edit was `restored` or `recreated`, it SHALL
say nothing was undone and name the changes. Each change SHALL be named by the user's own name for the item when one
is known, else by a plain type phrase such as "a panel"; the text SHALL NOT show an edit number, an internal kind or
operation name, an id, or `target.kind`. The message SHALL stay up long enough to read. When every edit was
`restored` or `recreated`, the UI SHALL keep saying "Undone." as before. This holds in the assistant conversation and
on the patch-set review page.

#### Scenario: One edit failed and one was not attempted after another was undone
- **WHEN** the user presses Undo on a three-edit set and the server answers 200 with one edit `restored`, the panel
  "Sales" `failed`, and the Output "Revenue" `notAttempted`
- **THEN** the UI does not say "Undone." alone, says the undo was partial, names "Sales" and "Revenue" as not undone,
  and says the rest were undone, without `edit 1`, `failed`, `notAttempted`, `panel update`, or any id

#### Scenario: Nothing was undone even though the server answered 200
- **WHEN** the user presses Undo on a one-edit set and the server answers 200 with that edit `failed`
- **THEN** the UI says nothing was undone and names the change, and does not say "Undone."

#### Scenario: A change with no known name is named by its type
- **WHEN** an edit that was not undone targets an item whose name the UI does not know
- **THEN** the UI names it with a plain type phrase such as "a panel" or "a data source", never its id or a kind
  identifier such as `dataSource` or `pipelineStep`

#### Scenario: Every change that was not undone gets its own line
- **WHEN** three edits to three unnamed panels come back `failed` or `notAttempted`
- **THEN** the UI lists three changes, never merging them into one line

#### Scenario: A full undo is unchanged
- **WHEN** the server answers 200 with every edit `restored` or `recreated`
- **THEN** the UI says "Undone." as before, with the kept-data-source lines when undo kept a source

#### Scenario: Both surfaces
- **WHEN** a partial undo happens from the assistant conversation's applied toast or from the review page's applied
  toast
- **THEN** both show the same partial-outcome message
