## ADDED Requirements

### Requirement: Duplicating a blank-titled panel names the copy from the default title

When the duplicated panel's stored title is empty or whitespace-only, the copy's title SHALL be built from
`"Untitled Panel"` (for example `"Untitled Panel (copy)"`), never from the blank title.

#### Scenario: Stored blank title

- **WHEN** a panel whose stored title is `""` is duplicated
- **THEN** the copy's title is `"Untitled Panel (copy)"`

#### Scenario: Legacy blank copy title

- **WHEN** a panel whose stored title is `" (copy)"` (written by a blank-title duplicate before this change) is
  duplicated
- **THEN** the copy's title is `"Untitled Panel (copy)"`, never `"(copy) (copy)"` or `" (copy)"`
