## ADDED Requirements

### Requirement: Proposal- and assistant-authored REST roots keep their paging config

An inline `rest_api` root in a pipeline proposal (apply-proposal, the pipeline half of a combined proposal, and a proposal emitted by the workspace assistant's proposal tools) SHALL accept the same optional `pagination` object as REST source create. When the proposal is applied, the created source's stored config SHALL carry that `pagination` object unchanged, and a pipeline run over that source SHALL follow pages exactly as for a directly created source. A malformed `pagination` on such a root SHALL be rejected with `400` at proposal validate, analyze and apply, before anything is created; the message SHALL be the REST source create message for the same `pagination` (which names the offending field) prefixed with the root's address `roots[<i>].config: `. An inline REST root without `pagination` SHALL behave exactly as before this change. A proposal's root-schema dry run SHALL still issue exactly one request whether or not `pagination` is set.

#### Scenario: Proposal-authored paged source is stored with its paging config and pages on run
- **WHEN** a pipeline proposal (and, separately, a combined proposal) whose inline `rest_api` root carries `pagination: {style: "page", pageSize: 2}` is applied against a stub serving pages 1 and 2 of 2 rows each and an empty page 3
- **THEN** the created source's config carries the same `pagination` object on read, and a pipeline run over it makes exactly three requests (pages 1, 2, 3) and returns the 4 rows in page order

#### Scenario: Assistant-authored paged source keeps its paging config
- **WHEN** the assistant tests a `rest_api` config carrying `pagination` with `test_connection` and then proposes a pipeline whose inline root has that exact config
- **THEN** the proposal is accepted as verified, the emitted proposal carries the same `pagination` object, and applying that emitted proposal stores that object on the created source and a run over it pages exactly as in the proposal-authored scenario

#### Scenario: Assistant config tested without paging config is not verified for a paged proposal
- **WHEN** the assistant tests a `rest_api` config with no `pagination` and then proposes the same config with `pagination` added
- **THEN** the proposal is refused as unverified (test this exact config), while a `pagination: null` on either side is treated as absent

#### Scenario: Malformed paging config on a proposal root is rejected
- **WHEN** a proposal's inline `rest_api` root carries `pagination: {style: "offset"}` (no `limit`) or `maxRequests: 101`
- **THEN** proposal validate, analyze and apply each answer `400` with message `roots[0].config: pagination.limit is required` (respectively `roots[0].config: pagination.maxRequests must be an integer from 1 to 100`), and no source, connector or pipeline is created

#### Scenario: Proposal root without paging config is unchanged
- **WHEN** a proposal's inline `rest_api` root has no `pagination`
- **THEN** the created source's config has no `pagination` and a run against the same paged stub issues exactly one request, as before this change

#### Scenario: Proposal root-schema dry run stays single-request
- **WHEN** a proposal whose inline `rest_api` root carries `pagination` is analyzed or validated (root-schema dry run) against the paged stub
- **THEN** exactly one request reaches the stub
