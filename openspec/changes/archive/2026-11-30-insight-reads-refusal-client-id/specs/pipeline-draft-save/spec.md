## ADDED Requirements

### Requirement: An insight-reads refusal names Outputs by the keys the client sent
When `POST /api/pipelines/:id/draft/save` refuses an insight Output because its `reads.outputs` names an unknown
Output or another insight, the `400` message SHALL name the subject Output by its draft key: the `clientId` the
request gave an Output the save creates, and the stored id of an existing Output. No such message SHALL contain an id
the server generated during that save, and nothing SHALL be written.

#### Scenario: Created insight Output reads an unknown Output
- **WHEN** a draft creates an insight Output with clientId `draft-out-1` whose `reads.outputs` names an id that is not
  an Output of the pipeline, and the draft is saved
- **THEN** the response is `400` and its message names the subject as `draft-out-1`
- **THEN** the message contains no id the server minted for that Output, and nothing is written

#### Scenario: Existing insight Output reads another insight
- **WHEN** a draft edits an existing insight Output so its `reads.outputs` names another insight Output of the
  pipeline, and the draft is saved
- **THEN** the response is `400` naming the subject by its stored id and the offending Output by its stored id, and
  nothing is written
