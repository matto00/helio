# mcp-step-type-docs Specification

## Purpose
Lets an agent using helio-mcp read the full configuration contract of any pipeline step type, untruncated, from a
lookup that is pinned to what the backend accepts.

## Requirements

### Requirement: helio-mcp exposes a per-step-type config contract lookup

helio-mcp SHALL provide a tool that, given a step type, returns that type's full config contract (keys, allowed
values, defaults, and at least one valid example). It SHALL cover every step type `add_pipeline_step` accepts, and an
unknown type SHALL return an error listing the known types. The contract SHALL be returned in the tool result, not
only in a tool description.

#### Scenario: Filter contract is complete
- **WHEN** an agent requests the `filter` contract
- **THEN** the result documents `{combinator: "AND"|"OR", conditions: [{field, operator, value?}]}`, every supported
  operator, and that `value` is omitted for `is null`/`is not null`

#### Scenario: Every step type is covered
- **WHEN** the set of step types the backend registry marks authorable is compared with the lookup's types
- **THEN** they are equal

### Requirement: Step-writing tool descriptions name the lookup within the client description limit

The description of `add_pipeline_step` and of every other tool that accepts step configs SHALL begin with the list of
step types (named exactly as the backend accepts them) and a pointer to the lookup tool, and that beginning SHALL fit
within the measured MCP client description limit, so a client that truncates the description still sees both. Per-type
documentation an existing requirement places in a description MAY follow it. A test SHALL fail if the beginning grows
past the limit, if it names a type the backend does not accept, or if the filter contract the lookup returns loses any
supported operator.

#### Scenario: Pointer pushed past the limit fails the build
- **WHEN** a step-writing tool description's type list and pointer no longer fit within the limit
- **THEN** the helio-mcp test suite fails

#### Scenario: A wrongly named type fails the build
- **WHEN** a step-writing tool description lists a type the backend does not accept (for example `groupBy` for
  `groupby`)
- **THEN** the helio-mcp test suite fails

#### Scenario: Filter docs cut again fails the build
- **WHEN** the filter contract returned by the lookup omits a supported operator or the conditions shape
- **THEN** the helio-mcp test suite fails
