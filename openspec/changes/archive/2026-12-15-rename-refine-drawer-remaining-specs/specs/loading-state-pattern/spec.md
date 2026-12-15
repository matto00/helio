## MODIFIED Requirements

### Requirement: Short in-place work continues to use the accent border-spinner
The system SHALL continue to use the existing accent border-spinner, not a skeleton, for short in-place
work that occurs over already-rendered structure — specifically the table panel's paginated "load more",
`SourceDetailPanel`'s preview button label, the assistant's in-flight send indicator, the refinement
dialog's progress indicator, and the route-level `Suspense` fallback. No such indicator SHALL be replaced by a
skeleton, and panel polling behaviour SHALL NOT regress.

#### Scenario: Paginated load-more keeps its spinner
- **WHEN** a table panel fetches an additional page while rows are already rendered
- **THEN** the existing rows remain and the load-more control shows the accent border-spinner

#### Scenario: The route-level suspense fallback keeps its spinner
- **WHEN** a lazily-loaded route's chunk is fetching
- **THEN** the page-level fallback renders the accent border-spinner

