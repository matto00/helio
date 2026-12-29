## MODIFIED Requirements

### Requirement: Every withSystemContext callsite carries a bypass justification comment
Each call to `withSystemContext` in repository or service code SHALL have an inline
Scaladoc or block comment explaining why ACL bypass is correct for that specific
caller.

#### Scenario: ResourceTypeRegistry resolver is justified
- **WHEN** the `ResourceTypeRegistry` resolver calls `findByIdInternal`
- **THEN** the callsite has a comment stating it resolves ownership FOR the ACL
  check (chicken-and-egg) and therefore BYPASSRLS is required

#### Scenario: Background and pipeline callers are justified
- **WHEN** `PipelineRunRepository` internal methods,
  `NodeSnapshotRepository`, `SourceSchemaHealthCheck`, or `DemoData` call
  `withSystemContext`
- **THEN** each callsite has a comment stating the pipeline/boot ACL gate that
  makes bypass safe for that caller

