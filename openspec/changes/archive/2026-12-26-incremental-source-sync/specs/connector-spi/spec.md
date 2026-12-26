## MODIFIED Requirements

### Requirement: Sync-marker seam on the read path
Every source read SHALL accept an optional sync marker, either a since-instant or an opaque cursor, defaulting to none:
the SPI `fetch`, and the run-path reads the engine actually calls (the REST in-unit fetch and the SQL pooled fetch).
The engine's source load SHALL pass none in this change. No current driver uses a marker: REST and SQL SHALL send the
same request or query and return the same rows whether a marker is passed or not. The marker exists only so
incremental pulls of SQL and REST sources (the changes that follow HEL-606) can pass one from the source through the load without
changing these signatures again. A webhook source in `incremental` mode passes none: a push source resumes from nothing.

#### Scenario: A marker is ignored on the REST run path
- **WHEN** a REST source is read through the run path once with no marker and once with a since-instant marker
- **THEN** both reads send the identical request (method, URL, query, headers, body) and return the same rows

#### Scenario: A marker is ignored on the SQL run path
- **WHEN** a SQL source is read through the pooled run path once with no marker and once with a cursor marker
- **THEN** both reads run the identical query and return the same rows

#### Scenario: Runs pass no marker
- **WHEN** a pipeline run loads its REST and SQL roots
- **THEN** each read is called with no marker
