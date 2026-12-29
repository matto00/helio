## MODIFIED Requirements

### Requirement: Ignore rules cannot hide updates by mistake

Every `ignore` rule SHALL name a dependency and the update levels it leaves out, so that security updates still arrive.
No rule SHALL use `versions`, and no update block SHALL set `allow`, because both also limit security updates. The
grouping check SHALL fail on an unknown key or value in a rule, on a rule without `update-types`, on a rule with
`versions` and on a block with `allow`.

#### Scenario: A misspelled update type is rejected

- **WHEN** an `ignore` rule lists `semver-major` without its `version-update:` prefix
- **THEN** the check exits non-zero and names the rule and the block

#### Scenario: A rule that hides every update is rejected

- **WHEN** an `ignore` rule names a dependency and neither `update-types` nor `versions`
- **THEN** the check exits non-zero and names the rule

#### Scenario: A new versions rule is rejected

- **WHEN** an `ignore` rule of any package uses `versions`, alone or beside `update-types`
- **THEN** the check exits non-zero and names the rule

#### Scenario: An allow list is rejected

- **WHEN** an update block sets `allow`
- **THEN** the check exits non-zero and names the block
