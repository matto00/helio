## ADDED Requirements

### Requirement: An unparseable body never reaches the log

When a REST read gets a 2xx reply that is not valid JSON, the server log SHALL hold the failure category, the exception's class and the body's byte length, and MUST NOT hold any part of the body, in the message or in an attached exception. A stored legacy REST config that cannot be decoded at startup SHALL be logged by source id and exception class only.

#### Scenario: A reply that echoes a credential
- **WHEN** a REST source answers `200` with a non-JSON body holding a token
- **THEN** the read fails with `Failed to parse JSON response` and the token appears nowhere in the logged event, its exception included
