## ADDED Requirements

### Requirement: The pipelines list loads on a direct deep link
When the app is opened directly at a pipelines URL (for example `/pipelines/:id` from a bookmark or a fresh tab), with no
earlier in-app navigation, the pipelines list SHALL be requested and both the desktop pipelines side list and the phone
pipelines item sheet SHALL list the same pipelines as after in-app navigation, including pipelines shared with the user.
The phone sheet SHALL NOT show the "Build your first pipeline" empty state to a user who has pipelines. A pipelines list
that is already loaded SHALL NOT be requested again because of this.

#### Scenario: Cold deep link at 390 px
- **WHEN** a user who owns pipeline "Revenue" and is a grantee of a shared pipeline opens `/pipelines/<Revenue id>` in a
  fresh page at 390px and opens the pipelines sheet
- **THEN** the sheet lists "Revenue" and the shared pipeline (with its "Shared" subtitle), and no empty state is shown

#### Scenario: Cold deep link at desktop
- **WHEN** the same user opens `/pipelines/<Revenue id>` in a fresh page at 1280px
- **THEN** the pipelines side list shows "Revenue" and the shared pipeline without any in-app navigation

#### Scenario: No duplicate list request
- **WHEN** the pipelines list is already loaded and the user navigates to a pipeline
- **THEN** no additional pipelines list request is made for the sheet
