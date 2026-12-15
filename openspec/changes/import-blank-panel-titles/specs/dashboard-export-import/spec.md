## ADDED Requirements

### Requirement: Import normalizes panel titles like panel create

`POST /api/dashboards/import` SHALL store each imported panel's title normalized by the same rule `POST /api/panels`
applies: surrounding whitespace is trimmed, and an empty or whitespace-only title is stored as `"Untitled Panel"`.
A blank title SHALL NOT cause the import to be refused, so a snapshot exported from a dashboard that already stores a
blank title still re-imports.

#### Scenario: Blank title becomes the default title

- **WHEN** a snapshot whose panel has title `"   "` (or `""`) is imported
- **THEN** the response is `201` and the created panel's title, in the response and when listed afterwards, is
  `"Untitled Panel"`

#### Scenario: Surrounding whitespace is trimmed

- **WHEN** a snapshot whose panel has title `"  Revenue  "` is imported
- **THEN** the created panel's title is `"Revenue"`
