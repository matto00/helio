## ADDED Requirements

### Requirement: A refinement patch set SHALL reach only hosts the user saved or typed

Before any preview or dry run, every inline `rest_api` or `sql` root of a `pipeline` create edit in a refinement patch
set SHALL be checked against the hosts the user owns (their saved connectors, `rest_api` sources and `sql` sources) and
the hosts the user typed in their own messages of that refinement conversation (the current message and the messages
of earlier successful turns). Text the server adds to the model conversation (grounding, repair prompts, earlier model
output) SHALL NOT count as typed by the user. A root whose host
is neither SHALL be refused, and no request or connection SHALL be made to it. A root that references a saved source
by `sourceId` is not subject to this check.

#### Scenario: An injected host makes no request
- **WHEN** the model's patch set creates a pipeline with an inline `rest_api` root whose URL host the user never typed
  and does not own
- **THEN** no request is sent to that host, and the patch set is not returned as valid

#### Scenario: An injected SQL host makes no connection
- **WHEN** the model's patch set creates a pipeline with an inline `sql` root whose host and port the user never typed
  and does not own
- **THEN** no connection is opened to that host

#### Scenario: A typed host is admitted
- **WHEN** the user's own refinement message contains the URL the inline `rest_api` root uses
- **THEN** the preview runs as before

#### Scenario: A saved host is admitted
- **WHEN** the inline root's host and port match one of the user's saved sources or connectors
- **THEN** the preview runs as before

### Requirement: A refinement patch set SHALL NOT disable SQL TLS verification without the user's own request

An inline `sql` root of a `pipeline` create edit in a refinement patch set whose `tlsMode` is present, non-null and not
`"verify"` SHALL be refused before any connection or preview unless the user asked to turn TLS verification off in
their own messages of that refinement conversation, under the same consent rule the in-app assistant uses.

#### Scenario: The user did not ask
- **WHEN** the model's patch set carries an inline `sql` root with `tlsMode: "insecure"` and no user message asked for it
- **THEN** no connection is opened and the patch set is not returned as valid

#### Scenario: The user asked
- **WHEN** the user's own refinement message asks to use insecure TLS for that source and the host is admitted
- **THEN** the preview runs as before

### Requirement: A refused refinement root SHALL use the existing repair and error path

A host or TLS refusal SHALL be treated like any other preview validation failure: it is sent to the model as the one
repair round, and if the repaired patch set is still refused the request fails with the existing `422`
invalid-proposal error. Because that error is shown to the user, the refusal text SHALL tell the user how to proceed
(include the URL in their own message, use a saved source, or ask for insecure TLS in their own message) and SHALL NOT
instruct anyone to ask the user or to run a connection test. The refusal text SHALL NOT include a URL path, query,
header, body, credential or database name.

#### Scenario: A grounding-only host is refused
- **WHEN** a host appears only in a saved resource's name or description that the server put in the model's context,
  and the user never typed it
- **THEN** an inline root using it is refused and no request is made

#### Scenario: A repaired patch set drops the injected host
- **WHEN** the first patch set is refused for its host and the repaired one has no inline root
- **THEN** the repaired patch set is returned as valid
