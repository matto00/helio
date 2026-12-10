# panel-group-type Specification

## Purpose
Defines the stored `group` panel kind: a panel that holds 2 to 8 member panels of the same dashboard, each with an
optional role, plus an arrangement, and the server-side membership invariants every write path enforces.

## Requirements

### Requirement: A group is a registered panel kind with a members-and-arrangement config

The system SHALL provide a panel kind with the discriminator `group` whose config is `{members, arrangement}`.
`members` SHALL be an ordered list of `{panelId, role?}` entries; `role`, when present, SHALL be one of `hero`,
`headline`, `body`, `detail`, `supporting`. `arrangement` SHALL be one of `auto`, `stack`, `media-left`, `media-right`,
`overlay`, and SHALL default to `auto` when absent on create. Member order and roles SHALL be preserved across
persistence and every read. A group SHALL require no Output binding and store no member geometry.

#### Scenario: A group is created and read back
- **WHEN** the owner creates a `group` panel on a dashboard with members `[{panelId: A, role: "hero"}, {panelId: B}]`
  and no arrangement, where A and B are ungrouped, non-group panels of that dashboard
- **THEN** the response and every later panel-list read carry `type: "group"`, the two members in that order with A's
  role `hero` and B with no role, and `arrangement: "auto"`

#### Scenario: The registry accepts the group kind
- **WHEN** the canonical panel kind set is read
- **THEN** it contains `group` alongside the existing kinds, and the default panel type is unchanged

### Requirement: The server rejects an invalid group on every write path

On create, single update, batch create and batch update of a `group` panel the system SHALL answer `400` naming the
problem, and write nothing, when: the group has fewer than 2 or more than 8 members; a member id repeats; a member id is
not a panel of the group's dashboard; a member is itself a `group`; a member is the group itself; a member already
belongs to another group; a role or arrangement is not a known value. A write that would make a group a member of
another group SHALL be rejected the same way. Two concurrent writes that would put one panel into two groups SHALL NOT
both succeed.

#### Scenario: Too few or too many members
- **WHEN** a group is created with 1 member, or with 9 members
- **THEN** the response is `400` and no panel is created

#### Scenario: A panel in two groups
- **WHEN** panel A is a member of group G1 and a request creates group G2 with A as a member
- **THEN** the response is `400` naming the conflicting membership and G2 is not created

#### Scenario: Nesting
- **WHEN** a request creates or updates a group whose members include another `group` panel
- **THEN** the response is `400` and nothing is written

#### Scenario: Unknown role
- **WHEN** a member carries `role: "banner"`
- **THEN** the response is `400` naming the role

#### Scenario: A member from another dashboard
- **WHEN** a member id belongs to a panel on a different dashboard, or to no panel
- **THEN** the response is `400` and nothing is written, and the message does not reveal whether that id exists

#### Scenario: Concurrent claims of one panel
- **WHEN** two requests concurrently create two groups that both list panel A
- **THEN** exactly one succeeds and the other answers `400`

### Requirement: More than one hero is accepted with a warning

A valid group with more than one `hero` member SHALL be written, and the create/update response SHALL carry a
`warnings` list containing a message that names the multiple heroes. A response with no warning SHALL omit `warnings`
or carry an empty list; the field is additive and absent from panel-list reads.

#### Scenario: Two heroes
- **WHEN** a group is created with two members whose role is `hero`
- **THEN** the response is `201`, the group is stored, and `warnings` holds one message about multiple heroes

### Requirement: Members leave the grid layout and return to it

When a panel becomes a member of a group the system SHALL remove that panel's items from every breakpoint of the
dashboard's stored layout in the same write. When a member is removed from a group, or its group is deleted, the
system SHALL place that panel back into every breakpoint of the stored layout in the same write. A group created from
members that all hold items at a breakpoint SHALL take their bounding box there only when that box covers no other
panel's item; otherwise it SHALL get the default placement. A member panel deleted by any path (the panel delete route,
an Output, pipeline, step or data-source delete, a contents replace) SHALL simply stop being drawn: a group whose stored
members include deleted panels SHALL remain readable and render its live members, and a later config write SHALL be
validated only against the members it submits. The response to a group create and to a config update that changes
membership SHALL carry the dashboard's new layout and layout version. Deleting a group SHALL keep answering `204` with
no body; the client SHALL re-read the dashboard afterwards. Before any of these writes the client SHALL wait for any
pending or in-flight layout save to settle, so a membership write never discards an unsaved layout edit or causes a
layout-save conflict.

#### Scenario: Grouping removes the members' grid items
- **WHEN** a group is created with members A and B
- **THEN** the stored layout has an item for the group and no item for A or B at any breakpoint, and the response
  carries that layout and its version

#### Scenario: The bounding box would cover another panel
- **WHEN** members A at (0,0) and B at (6,10) are grouped while a non-member C sits at (0,5)
- **THEN** the group gets the default placement and the stored layout has no overlap

#### Scenario: Deleting a group returns its members
- **WHEN** a group with members A and B is deleted
- **THEN** A and B still exist and each has an item at every breakpoint of the stored layout

#### Scenario: A member removed by an Output delete cascade
- **WHEN** member A of a group is an Output panel and its Output (or pipeline) is deleted
- **THEN** the dashboard still loads, the group draws its remaining live members, and saving the group's settings
  without A succeeds

### Requirement: Slice-2 paths do not break on a dashboard with a group

Dashboard duplicate and import SHALL remap every group member id to the copied panel's id and SHALL drop a member id
that has no copied panel (a deleted member), so no group ever references a panel of another dashboard; a group left
with fewer than 2 members by that drop SHALL be accepted, while an import with a repeated member id, one panel listed by
two groups, a member that is a group, an unknown role or arrangement, or more than 8 members SHALL be a `400`. A member
id in an import file that names no panel of that file is dropped, not refused. Duplicating a single `group` panel SHALL answer a `400` with a clear message rather than
creating a group that shares members. Export, the public and share-token panel list, the dashboard-changes and
panel-status reads, and the patch-set preview SHALL complete without error on a dashboard holding a group, and SHALL
lose no panel.

#### Scenario: Duplicating a dashboard with a group
- **WHEN** a dashboard holding group G with members A and B is duplicated
- **THEN** the copy holds a group whose members are the copies of A and B, never A or B themselves

#### Scenario: Duplicate and re-import after a member's Output was deleted
- **WHEN** a member of group G was removed by deleting its Output, and the dashboard is then duplicated, and also
  exported and the export imported
- **THEN** both succeed, neither copy's group references a panel of the source dashboard, and no live panel is lost

#### Scenario: Duplicating a group panel
- **WHEN** `POST /api/panels/:id/duplicate` targets a group
- **THEN** the response is `400` and nothing is written
