# resource-display-names Specification

## Purpose
A shared, framework-free formatter that turns workspace object references and fields into plain words, so every
surface that shows objects to people (assistant tool steps, proposal reviews) names them the same way and never prints
a raw id.

## Requirements

### Requirement: Objects are labelled by name, else by type, never by id
The shared formatter (`frontend/src/shared/resourceNames/`) SHALL label an object reference as "the <name> <kind>"
when a name resolves and as the kind's type phrase ("a dashboard") otherwise, and SHALL never return the id. It SHALL
map wire kinds (including `dataType` and every patch-set target kind) to one kind set. Its name index SHALL be looked
up by id alone (returning the kind and an optional name), SHALL list its known ids, and SHALL be composable from tool
results and a separate store adapter that builds an index from loaded workspace state.

#### Scenario: A named dashboard
- **WHEN** a dashboard reference whose id resolves to "Sales overview" is labelled
- **THEN** the label is "the Sales overview dashboard"

#### Scenario: An unresolved Output
- **WHEN** an Output reference whose id resolves to no name is labelled
- **THEN** the label is "an Output" and contains no part of the id

### Requirement: Fields are labelled in plain words and noise is identifiable
The formatter SHALL turn field keys into plain labels, identify noise fields (ids, `*Id` keys, `createdAt`,
`updatedAt`, `lastUpdated`, `ownerId`), format scalar values as short plain text, recognise id-shaped strings, and
redact secret values. Its core SHALL import no React or Redux code (only the store adapter may import Redux types), so
the proposal review screens can reuse it.

#### Scenario: A timestamp key is labelled and flagged as noise
- **WHEN** the key `createdAt` is formatted
- **THEN** its label is "Created at" and it is a noise field

#### Scenario: A long ordinary word is not an id
- **WHEN** "internationalization" is checked
- **THEN** it is not recognised as an id, while a UUID and `dt_a1b2c3` are
