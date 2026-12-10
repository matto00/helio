# panel-group-rendering Specification

## Purpose
Defines how a panel group is drawn on the desktop dashboard grid: one title and footer, members placed from roles,
member kinds and width at render time, a height that always fits its content, automatic grouping by title, and how a
group is edited.

## Requirements

### Requirement: Members get a default role from their kind

A member with no stored role SHALL be given one at render time: an image panel, or the first chart among the members,
is `hero`; a single-value metric is `headline`; markdown, text and insight are `body`; table and collection are
`detail`; any other chart or metric is `supporting`. A stored role SHALL always win over the default.

#### Scenario: Image and markdown with no roles
- **WHEN** a group holds an image member and a markdown member, neither with a role
- **THEN** the image is drawn as the hero and the markdown as the body

### Requirement: A group lays its members out by arrangement

A group SHALL draw one shared title and one footer for all its members, never a title or footer per member. With
arrangement `auto` it SHALL place headlines in a strip along the top, the hero in the main area, body beside the hero
when the group is wide and under it when narrow (with a capped reading width), detail full width at the bottom and
supporting members in an even row. The presets `stack`, `media-left`, `media-right` and `overlay` SHALL pin the hero and
body placement. Each member SHALL keep its own Output, settings and refresh.

#### Scenario: News overview pattern
- **WHEN** an ungrouped image panel and markdown panel with the same title sit side by side and no arrangement was
  chosen
- **THEN** they are drawn as one automatic group with one title and one footer, the image on top and the text below it

#### Scenario: Stored group default
- **WHEN** a stored group of an image and a markdown member has arrangement `auto` and is at least 8 columns wide at lg
- **THEN** the text is drawn beside the image; below that width it is drawn under the image

#### Scenario: Media left
- **WHEN** the same group has arrangement `media-left`
- **THEN** the image is drawn to the left of the text

### Requirement: A group never scrolls and the panels below make room

At every desktop breakpoint, in view mode and in layout edit mode, a group's own container SHALL never show a
scrollbar (its scroll height SHALL not exceed its client height) and SHALL never clip its content. Its height SHALL be
the larger of its stored grid height (a minimum) and its content, and panels below it in the columns it spans SHALL move
down so that the next panel starts one grid gap below the group. A member MAY scroll inside its own slot. Moving
another panel in edit mode SHALL NOT persist the pushed-down positions or raise a group's stored height.

#### Scenario: Long markdown
- **WHEN** a group's markdown member is longer than the group's stored grid height at lg, md and sm widths
- **THEN** the group has no scrollbar, shows its whole content, and the panel below it starts one grid gap below its
  bottom edge

### Requirement: Automatic grouping applies only to panels in no group

Adjacent panels with the same title (ignoring case and spacing) that belong to no group SHALL render as one automatic
group by default (desktop grid, phone stack, public and share-token views, home thumbnails and tidy), with roles from
the defaults and arrangement `stack` until the user picks another. A panel that is a member of a stored group SHALL never take part in an
automatic group, and a stored group panel SHALL never be merged with another panel by title.

#### Scenario: Explicit group wins
- **WHEN** panels A and B are members of a stored group titled "Story" and an ungrouped panel C titled "Story" sits next
  to the group
- **THEN** the stored group is drawn with A and B, and C is drawn as its own panel

### Requirement: A group is edited as one item and through its settings

In layout edit mode a stored group SHALL move and resize as one grid item. The group's settings SHALL let the owner or
an editor add a member (from the dashboard's panels that are in no group and are not groups), remove a member, reorder
members, set or clear each member's role and choose the arrangement; saving SHALL write the group's config through the
validated update path and surface a `400` message or a hero warning to the user. The add-panel menu SHALL offer
creating a group from two or more eligible panels.

#### Scenario: Reorder and set a role
- **WHEN** an editor moves the second member above the first and sets its role to `hero`, then saves
- **THEN** the stored members are in the new order with that role, and the group redraws accordingly
