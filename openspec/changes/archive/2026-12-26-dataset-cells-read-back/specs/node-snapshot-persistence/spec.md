## ADDED Requirements

### Requirement: Stored rows holding U+FFFF are readable
The system SHALL read back unchanged a text value or a name holding U+FFFF from every stored row and schema that allows
one: saved pipeline rows, saved run payloads, Output history, dataset rows stored before writes were checked, and the
stored schema of a source or an Output. A copy of such a value that the system stores itself (an assistant conversation, an
authoring conversation, the undo journal) SHALL read back too. A run over rows a source read handed over with the character
in them SHALL NOT fail because of it, unless the run writes it into a dataset.

#### Scenario: An assistant conversation quotes such a cell
- **WHEN** an assistant tool result holds a sample row with U+FFFF and the conversation is saved
- **THEN** the conversation can be opened and continued

#### Scenario: A source's rows hold U+FFFF
- **WHEN** a pipeline reads a REST source whose JSON holds U+FFFF, written as an escape, in a value and in a field name
- **THEN** the run succeeds, the Output's rows and its stored payload return the value and the name unchanged, and so does a dashboard
  panel on an Output whose own settings do not name that field

#### Scenario: A dataset row stored before the check
- **WHEN** a dataset already holds a row with U+FFFF in a cell
- **THEN** its rows, its preview and a run read it, more rows can be appended, and the cell can be edited or the row
  deleted
