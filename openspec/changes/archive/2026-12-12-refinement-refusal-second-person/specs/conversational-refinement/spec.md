## MODIFIED Requirements

### Requirement: A refused refinement root SHALL use the existing repair and error path

A host or TLS refusal SHALL be treated like any other preview validation failure: it is sent to the model as the one
repair round, and if the repaired patch set is still refused the request fails with the existing `422`
invalid-proposal error. A refusal SHALL carry two texts. The text sent to the model in the repair round SHALL say which
root was refused and why, and MAY name the refused host and port. The text in the `422` error, which the refinement
drawer shows the user verbatim, SHALL address the user in the second person, SHALL tell the user how to proceed
(include the address in their own message, use a saved source, or ask for insecure TLS in their own message), and SHALL
NOT name any host or port. Neither text SHALL instruct anyone to ask the user or to run a connection test, and neither
SHALL include a URL path, query, header, body, credential or database name; for an inline `sql` root that means none of
its `database`, `user` or `password` values, and a TLS refusal names no host in either text.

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

#### Scenario: The user-facing refusal is second person and names no host
- **WHEN** an inline `rest_api` or `sql` root is refused for its host, or an inline `sql` root for `tlsMode`, in both
  the first and the repaired patch set
- **THEN** the `422` body addresses the user as "you", names no host or port and no edit or root path, and tells the
  user how to proceed

#### Scenario: The model's repair text still names the refused host
- **WHEN** the first patch set is refused for its host
- **THEN** the repair round sent to the model names the refused host and port, so a repaired set that repeats the same
  host is refused again and no request is made to it
