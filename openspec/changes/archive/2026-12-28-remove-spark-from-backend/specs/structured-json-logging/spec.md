## ADDED Requirements

### Requirement: java.util.logging records reach the backend's log

From the point in start-up where the database pools exist, the backend SHALL route `java.util.logging` records through its Logback configuration, so a library that logs that way produces the same kind of line as every other logger, and SHALL leave no `java.util.logging` console handler on the root logger. Installing the route more than once SHALL NOT duplicate a record. A record at the default `java.util.logging` level or above SHALL keep its level and logger name; `LOG_LEVEL` applies to it like to any other record.

#### Scenario: A library's warning is one structured line

- **WHEN** the backend runs with `LOG_FORMAT=json` and a library logs a warning through `java.util.logging`
- **THEN** the log gets one JSON line with that message, the library's logger name and a WARN `severity`, and stderr gets nothing

#### Scenario: Installing twice does not duplicate

- **WHEN** the route is installed a second time in one process and a record is logged
- **THEN** the record appears once
