## ADDED Requirements

### Requirement: The refresh mode of a saved source can be changed
The owner of a `gcs` or `s3` source SHALL be able to change `refreshMode` through the source config edit
(`source-config-edit`), under the rules create applies to the merged config: `newest` needs `objectMatch`, so an edit that
clears `objectMatch` on a `newest` source SHALL also clear `refreshMode` or be refused with `400`. `same` and `null` SHALL
both store the mode as absent.

#### Scenario: Switching to the newest file
- **WHEN** the owner of a prefix source patches `config: {refreshMode: "newest"}`
- **THEN** the mode is stored, and the schema, the preview and the next run are those of the newest matching object only

#### Scenario: One file cannot be newest
- **WHEN** the owner of a `newest` source patches `config: {objectMatch: null}` alone
- **THEN** the answer is `400` and the stored config is unchanged
