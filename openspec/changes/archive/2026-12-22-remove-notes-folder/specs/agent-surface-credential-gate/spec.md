## MODIFIED Requirements

### Requirement: Declared scan surfaces

The gate SHALL derive every file it scans from a single, in-script surface table. Each surface SHALL declare an
identifier, a root directory relative to the repository root, the file-inclusion rule for that root, and the set of
checks that apply to it. The table SHALL be the sole source of truth for the gate's coverage; no check may scan a
path that no surface declares. The declared surfaces SHALL include the trees into which delivery agents write
evidence and planning artifacts, and the documentation tree, so that a credential minted for live verification
cannot be committed into a transcript without failing the gate. The surface table SHALL NOT declare a root that the
repository no longer tracks, since a missing root fails the gate vacuously.

#### Scenario: The MCP client surface is scanned

- **WHEN** the gate runs against the repository
- **THEN** files under `helio-mcp/` (excluding `node_modules/` and `dist/`) are among the files it scans
- **AND** the success line reports a per-surface file count that includes that surface by name

#### Scenario: The delivery-evidence surfaces are scanned

- **WHEN** the gate runs against the repository
- **THEN** files under the planning-artifact (`openspec/`) and documentation (`docs/`) trees are among the files it
  scans
- **AND** each is reported by name with its own file count in the per-surface breakdown
- **AND** each is classified as covered by the coverage-drift guard rather than acknowledged-unscanned

#### Scenario: The removed notes tree is not a surface

- **WHEN** the gate runs against a repository with no `notes/` directory
- **THEN** it exits zero when no other violation exists
- **AND** its per-surface breakdown names no `notes` surface

#### Scenario: A planted key in the documentation tree fails the gate

- **WHEN** a file under `docs/` carries a vendor-prefixed credential-shaped value with no synthetic marker
- **THEN** the gate exits non-zero and names that file, never the matched value
- **AND** once the value is removed the gate exits zero again

#### Scenario: Coverage is reported, not asserted in prose

- **WHEN** the gate completes without violations
- **THEN** it prints the total number of files scanned and a per-surface breakdown, so the number is checkable
  against the surface table
