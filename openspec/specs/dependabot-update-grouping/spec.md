# dependabot-update-grouping Specification

## Purpose
Ensures dependency packages that share a compile-time or runtime contract are upgraded together in a single Dependabot pull request, and that the grouping is enforced by a check rather than maintained by convention.

## Requirements

### Requirement: Group assignment is unambiguous under first-match semantics

Dependabot documents that each dependency goes to the first group whose criteria it matches, and in practice prefers the group with the more specific pattern, counting a group without patterns as more specific than a wildcard. The two agree only when a name matches one group. The configuration SHALL therefore declare specific pattern-based groups before any broader catch-all group AND exclude every family member from each catch-all by name, so that a family member matches its family's group only.

#### Scenario: A dev-typed family member resolves to its family group

- **WHEN** a package is named by a pattern-based family group and is a development dependency that a broader group would also match without its exclusions
- **THEN** the package resolves to the pattern-based family group and matches no other group

### Requirement: Grouping is mechanically enforced

The repository SHALL provide a validation check that reads the dependency manifests and the Dependabot configuration, works out which groups match each dependency name whatever the declaration order, and fails when a declared co-versioned family does not resolve to exactly one group.

The check SHALL fail — not merely warn — when a declared family member is ungrouped, is matched by two groups, or is absent from the manifest it is declared against. The check SHALL run as part of the commit gate chain and as part of the `frontend` continuous-integration job.

#### Scenario: Configuration that splits a family is rejected

- **WHEN** the validation check runs against a Dependabot configuration in which a declared co-versioned family's members do not all resolve to the same group
- **THEN** the check exits non-zero and names the offending family and the groups its members resolved to

#### Scenario: Configuration that groups every family is accepted

- **WHEN** the validation check runs against a Dependabot configuration in which every declared co-versioned family resolves to exactly one group
- **THEN** the check exits zero

#### Scenario: A family declared against a package absent from the manifest is rejected

- **WHEN** the validation check runs and a declared family names a package that is not present in the manifest for that update configuration's directory
- **THEN** the check exits non-zero, so that the declaration cannot silently drift out of step with the manifest

### Requirement: Co-versioned families arrive as a single pull request (post-fortawesome)

Dependency packages that share a compile-time or runtime contract SHALL be declared as a named
Dependabot group so that an upgrade to any member arrives in the same pull request as the
corresponding upgrades to every other member, at every update level.

A family qualifies as co-versioned when a version mismatch between its members can fail a build or
verification gate that each member would pass on its own. The declared families are recorded in the
change's design document, each with the contract that binds it.

#### Scenario: echarts family upgrades together

- **WHEN** Dependabot finds new versions for any of `echarts` or `echarts-for-react`
- **THEN** all available upgrades among those two packages are proposed in one pull request, not one
  pull request per package

#### Scenario: An unrelated package is not swept into a family group

- **WHEN** Dependabot finds a new version for a production dependency that belongs to no declared
  family, such as `axios`
- **THEN** that upgrade is not attached to any family group

### Requirement: helio-mcp receives grouped automatic update pull requests

The Dependabot configuration SHALL cover the `helio-mcp` package on the same weekly cadence and labelling as the other
npm packages, with `@modelcontextprotocol/sdk` and its peer `zod` declared as one co-versioned family group ahead of
the bundles, and the grouping validation check SHALL cover that family.

#### Scenario: SDK and zod upgrade together

- **WHEN** Dependabot finds new versions for `@modelcontextprotocol/sdk` or `zod` in `helio-mcp`
- **THEN** the available upgrades are proposed in one pull request

#### Scenario: Grouping check covers helio-mcp

- **WHEN** the grouping validation check runs and a `helio-mcp` production dependency belongs to no declared family
  or independent entry
- **THEN** the check exits non-zero naming the dependency

### Requirement: Patch and minor updates arrive in one bundle per ecosystem

The Dependabot configuration SHALL put every npm patch and minor update of the root, `frontend` and `helio-mcp` packages that belongs to no declared family into one group, and SHALL give the sbt and GitHub Actions ecosystems one patch-and-minor group each. A dependency that can never pass CI without a manual change elsewhere MAY be kept out of the bundle.

#### Scenario: Updates from three npm directories share one pull request

- **WHEN** Dependabot finds a minor update for `axios` in `frontend`, a patch for `express-rate-limit` in `helio-mcp` and a minor for `prettier` in the root
- **THEN** all three resolve to the same group

### Requirement: Major updates never share a pull request with patch and minor updates

Every group that is not a declared family's group SHALL state its update levels and SHALL NOT list `major`, so that a
major arrives as a pull request of its own. The grouping check SHALL fail when such a group omits its levels or lists
`major`.

#### Scenario: A bundle without update levels is rejected

- **WHEN** the check runs against a configuration whose catch-all group sets no `update-types`
- **THEN** it exits non-zero and names the group

#### Scenario: A group for majors is rejected

- **WHEN** the check runs against a configuration with a group that lists `major` and is no declared family
- **THEN** it exits non-zero and names the group

### Requirement: No dependency name matches two groups

No two groups of one update block SHALL match the same dependency name, whatever their order or update levels, because
an open group pull request blocks every name it matches for all other groups. The grouping check SHALL fail otherwise.

#### Scenario: A major group beside a patch-and-minor group is rejected

- **WHEN** the check runs against a configuration with two groups that match the same packages at different update levels
- **THEN** it exits non-zero and names a package and both groups

#### Scenario: Two sbt groups that overlap are rejected

- **WHEN** an sbt group for `org.apache.*` stands beside one for `org.apache.pekko:*` without excluding it
- **THEN** the check exits non-zero and names the pattern and both groups

#### Scenario: A family member also matched by a bundle is rejected

- **WHEN** a family's group is declared first but a later bundle also matches one of its members
- **THEN** the check exits non-zero and names the member and both groups

### Requirement: A family group holds its whole family and nothing else

A declared family's group SHALL accept every update level, so that a family with a major in it still moves together, and SHALL match no other package of the manifests it covers. A family that has members in several directories of one block SHALL be declared for each of them.

#### Scenario: A group that holds everything is rejected

- **WHEN** the check runs against a configuration whose families all resolve to one group with `patterns: ["*"]`
- **THEN** it exits non-zero and names packages that do not belong to the family

#### Scenario: A family split by level is rejected

- **WHEN** a family's group sets `update-types`
- **THEN** the check exits non-zero and names the family

### Requirement: Security updates are never grouped or delayed by the configuration

No group SHALL apply to security updates, and a rule that leaves one update out of a bundle SHALL be written so that a security update of the same dependency still arrives.

#### Scenario: A security group is rejected

- **WHEN** a group sets `applies-to: security-updates`
- **THEN** the check exits non-zero and names the group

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

### Requirement: A configuration that loses updates unseen is rejected

The grouping check SHALL fail on a repeated key, a line that belongs to no mapping, a wrong `applies-to` or schedule
interval value, and a missing npm, github-actions or sbt update block.

#### Scenario: A second ignore key is rejected

- **WHEN** one update block has two `ignore` keys
- **THEN** the check exits non-zero and names the repeated key

### Requirement: One bad update can be left out of a bundle

The repository documentation SHALL say how to find the update that breaks a bundle, how to leave it out so that the rest still merges, and how to take it back in.

#### Scenario: A bundle fails because of one package

- **WHEN** a person follows the documented steps on a red bundle
- **THEN** they end with a rule that names one dependency, and the next bundle contains the other updates
