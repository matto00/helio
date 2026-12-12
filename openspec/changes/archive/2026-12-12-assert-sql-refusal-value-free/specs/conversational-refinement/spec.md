## MODIFIED Requirements

### Requirement: A refused refinement root SHALL use the existing repair and error path

A host or TLS refusal SHALL be treated like any other preview validation failure: it is sent to the model as the one
repair round, and if the repaired patch set is still refused the request fails with the existing `422`
invalid-proposal error. Because that error is shown to the user, the refusal text SHALL tell the user how to proceed
(include the URL in their own message, use a saved source, or ask for insecure TLS in their own message) and SHALL NOT
instruct anyone to ask the user or to run a connection test. The refusal text SHALL NOT include a URL path, query,
header, body, credential or database name; for an inline `sql` root that means none of its `database`, `user` or
`password` values, and a TLS refusal names no host either.

#### Scenario: A grounding-only host is refused
- **WHEN** a host appears only in a saved resource's name or description that the server put in the model's context,
  and the user never typed it
- **THEN** an inline root using it is refused and no request is made

#### Scenario: A repaired patch set drops the injected host
- **WHEN** the first patch set is refused for its host and the repaired one has no inline root
- **THEN** the repaired patch set is returned as valid

#### Scenario: A refused SQL root's message carries no connection values
- **WHEN** an inline `sql` root is refused, for its host or for `tlsMode` without consent
- **THEN** the refusal text, and the `422` body the user sees, contain none of that root's `database`, `user` or
  `password` values, and the TLS refusal contains no host
