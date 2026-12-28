## ADDED Requirements

### Requirement: A rename leaves the stored config alone

A rename of a data source (a `PATCH /api/data-sources/:id` with only `name`, or a patch set's data source edit, its
rollback or its undo) SHALL write the name and the update time only. It SHALL NOT write the source's config, so a config
edit saved while the rename is being applied is kept.

#### Scenario: A rename keeps a config edit it did not see

- **WHEN** the owner switches a SQL source to `tlsMode: "verify"` while a rename that read the source before that is
  being applied
- **THEN** the source has the new name and its stored `tlsMode` is `verify`
