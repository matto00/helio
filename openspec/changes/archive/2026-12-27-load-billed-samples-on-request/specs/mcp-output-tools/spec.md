## MODIFIED Requirements

### Requirement: preview_outputs MCP tool
The MCP server SHALL expose `preview_outputs(pipelineId, outputId?)` over
`POST /api/pipelines/:id/preview?outputId=`, passing `outputId` through unchanged when present and
omitting the query param when absent, returning the `{outputs: [{outputId, preview}]}` envelope
verbatim in both arms.

For an Output whose rows come from a source that is billed per read, the tool SHALL return the server's refusal text
(see `billed-source-reads`), and its description SHALL say so.

#### Scenario: Agent previews a single Output
- **WHEN** an agent calls `preview_outputs` with `pipelineId` and `outputId`
- **THEN** the tool returns a `{outputs: [...]}` envelope containing exactly that Output's preview

#### Scenario: Agent previews all Outputs on a pipeline
- **WHEN** an agent calls `preview_outputs` with only `pipelineId`
- **THEN** the tool returns a `{outputs: [...]}` envelope containing every Output's preview, in the
  same shape as the single-Output arm
