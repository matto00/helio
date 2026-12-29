## MODIFIED Requirements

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

