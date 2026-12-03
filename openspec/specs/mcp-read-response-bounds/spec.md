# mcp-read-response-bounds Specification

## Purpose
Keeps helio-mcp's list, row and workspace-context reads small enough for an agent to read inline, by bounding every
default response and saying in the response itself when more remains and how to fetch it.

## Requirements

### Requirement: Bounded reads never exceed the response cap
`get_workspace_context`, the `helio://workspace/context` resource, `list_data_sources`, `list_pipelines` and
`get_dataset_rows` SHALL each return text no longer than the configured response cap, measured on the exact text
returned. A page that would exceed the cap SHALL be shortened by whole entities (sources, pipelines, rows), never by
cutting serialized text. A page SHALL always contain at least one entity when any remain; when that single entity
alone exceeds the cap the response SHALL say so explicitly. For the workspace context, the non-paged sections
(agent context, dashboards, pipeline shapes, connectors) are always returned; when they alone exceed the cap the
response SHALL report `truncation.structuralFloorExceedsBudget: true` and still return one data source or pipeline
when any remain. These two flagged cases are the only ones in which the cap is exceeded. For the workspace context
the cap is `WORKSPACE_CONTEXT_DEFAULT_BUDGET_BYTES` when that variable is set, else the read response cap.

#### Scenario: A large workspace stays under the cap with default arguments
- **WHEN** each bounded read is called with default arguments against a workspace of 40 sources, 70 pipelines and
  a 200-row dataset at realistic per-entity size
- **THEN** each response's text length is at most the response cap

#### Scenario: An explicit large limit is still capped
- **WHEN** `list_data_sources` is called with `limit: 500` on that workspace
- **THEN** the response is at most the response cap and is shortened to whole entries

#### Scenario: One oversized entity is still returned and flagged
- **WHEN** the first remaining entity alone serializes larger than the cap
- **THEN** the response contains that entity and a marker stating it exceeds the cap

#### Scenario: Oversized non-paged context sections are flagged
- **WHEN** the workspace context's non-paged sections alone exceed the cap
- **THEN** the response reports `structuralFloorExceedsBudget: true` and still contains one data source or pipeline

### Requirement: A shortened response says so and says how to continue
Whenever a bounded read returns fewer entities than remain (because of its page size or the cap), the response SHALL
carry, in the response itself, a marker stating that more remain, why it stopped (page size or cap), the count
returned and the total, and the exact argument values that fetch the next page. A response that returns everything
SHALL carry no next-page value. Following the next-page values from the first page until none is given SHALL return
every entity exactly once.

#### Scenario: Paging through every page returns every entity once
- **WHEN** an agent follows the next-page values of `list_data_sources`, `list_pipelines`, `get_dataset_rows` and
  `get_workspace_context` from the first page until none is given
- **THEN** the union of returned ids equals every id in the workspace and no id repeats

#### Scenario: A cap-shortened row page resumes after its last row
- **WHEN** `get_dataset_rows` shortens a page to fit the cap
- **THEN** its `nextCursor` is the `seq` of the last row it returned, so the next call starts at the first row it
  dropped

#### Scenario: A complete response carries no next page
- **WHEN** a bounded read returns every remaining entity
- **THEN** the response carries no next-page value

### Requirement: Small default page sizes
`list_data_sources`, `list_pipelines` and `get_dataset_rows` SHALL use a default page size small enough that a
default page of realistic entities fits under the cap, and SHALL still accept an explicit `limit` up to their
existing maximum. Internal callers of the same API methods (workspace context assembly, source preview lookup)
SHALL keep their existing page sizes.

#### Scenario: A default call returns a small page
- **WHEN** `list_pipelines` is called with no `limit`
- **THEN** it returns at most its documented default page size of pipelines

### Requirement: Lean list mode
`list_data_sources` and `list_pipelines` SHALL accept a `lean` option that returns, per entry, only its id, name, tag
(when set) and the one field a caller needs to choose an entry (a source's `type`, a pipeline's `lastRunStatus`),
with the same paging and marker behaviour as the full mode. Lean SHALL be opt-in; the default mode keeps every field
an entry carries today.

#### Scenario: Lean entries carry only the selection fields
- **WHEN** `list_data_sources` is called with `lean: true`
- **THEN** each entry carries only id, name, type and tag (when set)

### Requirement: list_pipelines pages with limit and offset
`list_pipelines` SHALL accept `limit` and `offset` and return a paged envelope (`items`, `total`, `offset`,
`limit` and the next-page marker) instead of a bare array, applied to the caller's pipelines in the server's order
(after any `tag` filter).

#### Scenario: Second page of pipelines
- **WHEN** `list_pipelines` is called with `offset: 20, limit: 20, lean: true` on a 70-pipeline workspace
- **THEN** it returns pipelines 21-40 of the server's order with `total: 70` (in full mode the same call may be
  shortened by the cap, with `page.next` giving the offset of the first pipeline it dropped)

### Requirement: Workspace context pages data sources and pipelines under the cap
`get_workspace_context` SHALL accept `dataSourceOffset` and `pipelineOffset`. It SHALL always return its
non-paged sections, then data sources from `dataSourceOffset` and pipelines from `pipelineOffset` in their existing
order while the response stays under the cap. Its truncation report SHALL carry, for data sources and pipelines,
the offset, the count returned, the total and the next offset when more remain, computed over the set the context
assembled. Data sources beyond the context's own 200-source fetch stay reported in
`paginationTruncatedResources`, and the page report then names `list_data_sources` with the offset to continue
from; the context's next offsets never point past the assembled set. The resource returns the first page.
Concise mode SHALL omit no more per-entity structure than it does today.

#### Scenario: A large workspace is read in pages
- **WHEN** `get_workspace_context` with `concise: true` is called on a 40-source/70-pipeline workspace
- **THEN** the response is under the cap, its truncation report gives the next offsets, and calling again with
  them returns the following entities

#### Scenario: More than 200 sources never loops
- **WHEN** the caller owns 250 data sources and follows the context's next offsets
- **THEN** paging ends after the 200 assembled sources, and the report names `list_data_sources` with offset 200

### Requirement: Descriptions point at the paging controls
The descriptions of the bounded reads SHALL state the default page size, that a response is capped, how the marker
reports more, and which parameters (`limit`, `offset`, `cursor`, `tag`, `lean`, the context offsets) fetch more or
less. Every description SHALL stay within 4096 characters.

#### Scenario: An agent can page without trial and error
- **WHEN** an agent reads `list_data_sources`' description
- **THEN** it names the default page size, `offset`, `tag` and `lean`, and the description is at most 4096
  characters
