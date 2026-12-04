# mcp-tool-description-cap Specification

## Purpose
Keeps every helio-mcp tool description within the MCP client description limit so no agent loses the tail of its
guidance, and keeps any guidance moved out of a description reachable from a named destination.

## Requirements

### Requirement: Every registered tool description fits the client description limit

Every tool helio-mcp registers SHALL have a non-empty description of at most 4096 characters, counted as JavaScript
string length (UTF-16 code units, the unit Claude Code compares), and at most 4096 UTF-8 bytes. A test SHALL enumerate
the tools from the server's live registry (the list an MCP client receives), not from a hard-coded list, and SHALL
fail naming each tool whose description exceeds either bound.

#### Scenario: A padded description fails the build
- **WHEN** any registered tool's description is longer than 4096 characters or 4096 UTF-8 bytes
- **THEN** the helio-mcp test suite fails and names that tool and its size

#### Scenario: A newly registered tool is covered without editing the test
- **WHEN** a new tool is registered with a description longer than 4096 characters
- **THEN** the same test fails without any change to it

### Requirement: Guidance moved out of a description stays reachable

When a paragraph of guidance is removed from a tool description to fit the limit, it SHALL remain available verbatim
from an existing destination (another tool's description, or the result of an existing lookup tool such as
`describe_step_type`), and the trimmed description SHALL name that destination. A test SHALL read each destination
through the MCP client (the tool list, or a tool call) and find every moved paragraph.

#### Scenario: Step contracts are read from the lookup
- **WHEN** an agent calls `describe_step_type` for any authorable step type
- **THEN** the result is that type's full contract, including the compute grammar for `compute`, which no step-writing
  tool description needs to repeat

#### Scenario: A moved paragraph disappears from its destination
- **WHEN** a moved paragraph is removed from its destination
- **THEN** the helio-mcp test suite fails naming the paragraph and the destination

### Requirement: Trimming changes only description text

Trimming descriptions SHALL NOT change any tool's name, title, annotations, input schema, output schema or handler
behaviour.

#### Scenario: Registry without descriptions is identical
- **WHEN** the registered tool list with descriptions removed is compared before and after a trim
- **THEN** the two are identical
