# pipeline-grantee-list Specification

## Purpose
Pipelines shared with a user (as viewer or editor) appear in that user's pipeline list and folders, marked as shared, with access re-checked on every request.

## Requirements

### Requirement: The pipeline list includes named-grant pipelines with the caller's role
`GET /api/pipelines?include=shared` SHALL return the pipelines the caller owns and the pipelines on which the caller
holds a named `viewer` or `editor` grant, each exactly once, each item carrying `accessRole` (`owner`, `editor` or
`viewer`; `owner` whenever the caller owns it). The optional `tag` filter SHALL apply to both. Order SHALL be
`updatedAt` descending, as for the owner list. Each shared item SHALL carry the same summary fields as an owned item,
including every root with its source id and name, and nothing about other grantees. `include` with any other value
SHALL be `400`.

#### Scenario: A viewer grantee sees the shared pipeline
- **WHEN** a user holding a named `viewer` grant on another user's pipeline requests `GET /api/pipelines?include=shared`
- **THEN** the response contains that pipeline with `accessRole: "viewer"`, its `ownerId` and all its roots, plus the
  caller's own pipelines with `accessRole: "owner"`

#### Scenario: An editor grantee is labelled editor
- **WHEN** a user holding a named `editor` grant requests `GET /api/pipelines?include=shared`
- **THEN** the shared pipeline carries `accessRole: "editor"`

#### Scenario: The default list stays owner-only
- **WHEN** a grantee requests `GET /api/pipelines` without `include=shared`
- **THEN** the shared pipeline is not in the response and every item carries `accessRole: "owner"`

#### Scenario: Unknown include value
- **WHEN** a caller requests `GET /api/pipelines?include=everything`
- **THEN** the response is `400` and nothing is listed

### Requirement: Grant changes take effect on the next list request
Access SHALL be evaluated on every request against the live grant rows, with row-level security enforced. A pipeline
whose grant to the caller has been revoked SHALL be absent from the caller's next `include=shared` list and from the
assignments of their next `GET /api/pipeline-folders`. A user with no grant SHALL never see another user's pipeline
in either response. The owner's folders and folder filings SHALL never appear in a grantee's response.

#### Scenario: A revoked grantee loses the pipeline
- **WHEN** the owner revokes a grantee's grant and the grantee then requests `GET /api/pipelines?include=shared` and
  `GET /api/pipeline-folders`
- **THEN** neither response mentions that pipeline

#### Scenario: A stranger never sees it
- **WHEN** a user with no grant on a pipeline requests `GET /api/pipelines?include=shared`
- **THEN** that pipeline is not in the response

#### Scenario: The owner's folders stay private
- **WHEN** the owner has filed a pipeline in their folder "Finance" and a grantee lists their folders and pipelines
- **THEN** neither the folder id nor the name "Finance" appears in any response to the grantee

### Requirement: Shared pipelines are marked and limited to the grantee's own actions in the lists
The Data Pipelines overview and the pipelines context list SHALL request the shared-inclusive list and SHALL mark each
pipeline whose `accessRole` is not `owner` with the same "Shared" marker the dashboard list uses, with "(Shared)" in
its accessible name. On a shared row the owner-only actions (Share, Delete) SHALL NOT be offered; "Move to" and drag
SHALL be. A missing or unknown `accessRole` SHALL be treated as not owned when the caller is not the `ownerId`. The
phone picker sheet and the desktop breadcrumb SHALL include shared pipelines, subtitled "Shared". Every other client
reader of the pipeline list SHALL keep seeing only owned pipelines.

#### Scenario: The breadcrumb and phone sheet name a shared pipeline
- **WHEN** a grantee opens a shared pipeline from the pipelines context list, on desktop and on a phone
- **THEN** the desktop breadcrumb shows the pipeline's name, and the phone picker sheet lists it with the subtitle
  "Shared"

#### Scenario: The grantee's overview marks the shared row
- **WHEN** a viewer grantee opens `/pipelines`
- **THEN** the shared pipeline's row shows "Shared", has no Share or Delete action, and offers "Move to"

#### Scenario: The owner sees no marker
- **WHEN** the owner opens `/pipelines`
- **THEN** none of their own pipelines shows "Shared"

#### Scenario: Owned-only consumers are unchanged
- **WHEN** a grantee with no pipeline of their own opens the onboarding checklist or the Output picker
- **THEN** they behave as for a user with no pipelines
