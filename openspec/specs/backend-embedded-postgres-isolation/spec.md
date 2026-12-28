# backend-embedded-postgres-isolation Specification

## Purpose
Guarantees that every backend test using embedded Postgres runs against the cluster it started itself, so a port collision between concurrently starting instances can never silently redirect a suite onto another suite's database.

## Requirements

### Requirement: Embedded Postgres starts are verified to reach their own cluster
Every embedded Postgres instance a backend test starts SHALL be confirmed, before any test code uses it, to be served by the cluster whose data directory that instance created. A start that reaches a different cluster SHALL be discarded without stopping or modifying the other cluster, and retried on a different port a bounded number of times. When every attempt fails, the start SHALL fail with an error that names the expected and observed data directories. An attempt that ends in any other way than being handed to the test SHALL NOT leave its own data directory behind (except when a server launched on it cannot be confirmed stopped, in which case the directory SHALL be kept rather than deleted from under that server), and SHALL stop any server launched on its own data directory, reporting the attempt's directory when that stop cannot be confirmed. Any server stop performed while discarding an attempt SHALL address only that attempt's own data directory, never a port, a process name, or a process found by search.

#### Scenario: A port collision is detected and retried
- **WHEN** a test starts embedded Postgres on a port another running cluster already holds
- **THEN** the start does not hand the test a connection to that other cluster, the attempt is retried on a different port, and the test receives an instance whose reported data directory is its own

#### Scenario: The foreign cluster is left intact
- **WHEN** a start attempt is discarded because it reached another cluster
- **THEN** that other cluster remains running and its data (roles, tables, rows) is unchanged

#### Scenario: The ownership check itself fails
- **WHEN** confirming which cluster served a start fails with an error (for example, the connection is closed because the cluster it reached is shutting down)
- **THEN** that attempt is treated as unverified: its own data directory is discarded, the error is recorded, and the start is retried within the bound rather than propagating the error to the test

#### Scenario: The ownership check is interrupted by a fatal throwable
- **WHEN** confirming which cluster served a start is ended by a fatal throwable (one that must not be swallowed, such as an interruption)
- **THEN** the attempt's own instance is closed and its own data directory is deleted, and that same throwable propagates unchanged without a retry

#### Scenario: The library's own start fails
- **WHEN** the embedded Postgres library's start throws before an instance is returned and before any server was launched on the attempt's data directory
- **THEN** the attempt's own data directory is deleted and the library's error propagates unchanged

#### Scenario: The library's own start fails after launching a server
- **WHEN** the embedded Postgres library's start throws before an instance is returned, but after it launched a server on the attempt's own data directory
- **THEN** that server is stopped by addressing the attempt's own data directory only, no server process for that directory remains, the directory is deleted, and the library's error propagates unchanged

#### Scenario: The attempt's own server cannot be confirmed stopped
- **WHEN** the library's start throws after launching a server on the attempt's own data directory, and stopping that server cannot be confirmed
- **THEN** the attempt's data directory is left in place rather than deleted from under a possibly running server, and the library's error propagates with the reason attached

#### Scenario: A discarded attempt never stops another cluster
- **WHEN** an attempt is discarded while another cluster is running on the same machine, including one listening on the attempt's port
- **THEN** that other cluster remains running and its data is unchanged

#### Scenario: Retries run out
- **WHEN** every bounded attempt reaches a cluster other than its own
- **THEN** the start fails loudly with an error naming the expected and observed data directories, and no test runs against a foreign cluster

#### Scenario: The unverified direct path is demonstrably unsafe
- **WHEN** an instance is started directly, without verification, on a port another cluster holds
- **THEN** a regression test observes that it reports the other cluster's data directory, documenting why direct starts are forbidden

### Requirement: Direct embedded Postgres starts are rejected mechanically
The backend test suite SHALL fail when any test source other than the shared startup helper starts embedded Postgres directly, and SHALL name each offending file. Comment-looking text inside a well-formed string literal SHALL NOT hide a direct start from this check, including literals using the `$"` escape of interpolated strings and backslash escapes inside `raw` interpolated strings.

#### Scenario: A spec starts embedded Postgres directly
- **WHEN** a test source calls the embedded Postgres builder's start, or the library's static start, outside the shared helper
- **THEN** the guard test fails and its message lists that file

#### Scenario: Every start goes through the helper
- **WHEN** no test source other than the helper starts embedded Postgres directly
- **THEN** the guard test passes

#### Scenario: A string-literal escape precedes a same-line direct start
- **WHEN** a test source line holds an interpolated string using the `$"` escape, or a `raw` interpolated string containing `\"`, whose content includes `//`, followed on the same line by a direct start
- **THEN** the guard reports that direct start

### Requirement: Test database roles and RLS enforcement are unaffected
Moving embedded Postgres starts onto the verified helper SHALL NOT change any test's role names, grants, `SET ROLE` configuration, or row-level-security enforcement. Test pools that run as a non-BYPASSRLS role SHALL still enforce RLS.

#### Scenario: An RLS harness still enforces RLS
- **WHEN** a harness whose app pool runs as a non-superuser, non-BYPASSRLS role starts through the helper
- **THEN** its RLS-enforcement assertion passes, and the same assertion fails if that role is granted BYPASSRLS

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
