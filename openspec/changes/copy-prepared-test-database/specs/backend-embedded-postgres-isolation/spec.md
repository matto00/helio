## ADDED Requirements

### Requirement: Test classes start from a copy of a prepared database
The shared startup helper's default start SHALL give each caller its own server on its own copy of a data directory that the same test process created, migrated with every migration on its classpath and stopped cleanly. The prepared directory SHALL NOT be reused by another process and SHALL be deleted when its process ends. A copy SHALL be deleted when its instance is closed.

#### Scenario: A class starts its database
- **WHEN** a test class uses the default start
- **THEN** its database already holds the full migration history, its own migrate call applies nothing, and its data directory is deleted when it closes the instance

#### Scenario: Two processes with different migrations run at once
- **WHEN** two prepared directories are built at the same time from different migration sets
- **THEN** each copy holds only the history of its own set

### Requirement: Only a complete, cleanly stopped cluster is copied
The helper SHALL copy a prepared directory only after its migration finished and its server is confirmed to have shut down cleanly. Otherwise the start SHALL fail and nothing SHALL be copied.

#### Scenario: The build fails half-way
- **WHEN** a migration fails while the prepared directory is being built
- **THEN** the requesting start fails with that error, no copy is made from that directory, and a later start builds a new one

#### Scenario: The server is running or was stopped abruptly
- **WHEN** the directory's server is still running, or was stopped without a clean shutdown
- **THEN** the directory is refused

### Requirement: A copied database equals a migrated one
The backend test suite SHALL compare a copied database with one migrated from empty, including role attributes and memberships, grants, row-level-security policies and flags, settings, extensions, functions, sequences, seeded rows and migration history, and SHALL fail on any difference or when a compared section is unexpectedly empty.

#### Scenario: The two databases match
- **WHEN** a copy and a freshly migrated database are compared
- **THEN** no section differs and every section expected to have content has content

#### Scenario: A security setting is lost in the copy
- **WHEN** a policy, a FORCE flag, a grant or a role attribute differs in the copy
- **THEN** the comparison reports it

### Requirement: Nothing leaks from one test class to the next
What one class does to its database, roles or server settings SHALL NOT be visible to another class, and the test suite SHALL fail if it is.

#### Scenario: Two classes run in one process
- **WHEN** one class writes rows, creates a role, changes a role setting, a server setting and a policy, and another class then starts its database
- **THEN** the second class sees none of these changes, in either order

### Requirement: Starting from an empty cluster is explicit and listed
A test that needs an empty cluster SHALL request it explicitly, and the test suite SHALL fail when a file that does so is not on the reviewed list, when a list entry is out of date, or when a file that migrates to a chosen version does not use a database started from an empty cluster.

#### Scenario: A new class asks for an empty cluster
- **WHEN** a test source requests an empty cluster and is not on the list
- **THEN** the guard fails and names the file

#### Scenario: A staged migration on a prepared copy
- **WHEN** a test source migrates to a chosen version but its database comes from the default start
- **THEN** the guard fails and names the file
