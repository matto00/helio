# panel-output-creator-standing Specification

## Purpose
Decides, at read time, whether a dashboard panel's bound Output may be served: only while the Output's creator still
holds edit standing on both the dashboard and the Output's pipeline. Covers every panel read path and the
"access removed" panel state.

## Requirements

### Requirement: A panel's Output is live only while its creator keeps edit standing

A panel's bound Output SHALL be **live** for a dashboard only when the Output's creator (the user recorded as the
Output's owner) is the dashboard's owner or holds an `editor` grant on that dashboard, AND is the owner of the
Output's pipeline or holds an `editor` grant on that pipeline. A `viewer` grant and a public grant SHALL NOT count.
The decision SHALL be made on every request from the current grant state, never cached across requests, and SHALL
NOT depend on who the caller is or on row-level security (it is the same for the owner, a grantee, a share-link
holder and a public viewer). The caller's own access rules on every route SHALL stay unchanged.

#### Scenario: Revoking the creator's dashboard grant stops the feed
- **WHEN** editor B placed a panel bound to B's own Output on owner A's dashboard, and A revokes B's grant
- **THEN** the next read of that panel's rows by A, by a viewer grantee and by a share-link holder returns no rows

#### Scenario: Downgrading the creator to viewer stops the feed
- **WHEN** A revokes B's editor grant and grants B `viewer` on the same dashboard
- **THEN** B's Output is not live on that dashboard

#### Scenario: Revoking the creator's pipeline grant stops the feed
- **WHEN** B created the Output on C's pipeline as a pipeline editor, and C revokes B's pipeline grant
- **THEN** B's Output is not live on any dashboard, including one B owns

#### Scenario: Re-granting restores the panel
- **WHEN** A grants B `editor` again on the dashboard
- **THEN** the next read serves B's panel rows again, with no other action

#### Scenario: The owner's own Output is unaffected
- **WHEN** the dashboard owner's panel is bound to an Output the owner created on the owner's own pipeline
- **THEN** it is live, whatever grants exist on the dashboard

### Requirement: Every panel read path withholds a non-live Output

For a panel whose Output is not live, every read path SHALL withhold the Output's data, metadata and times:
- the panel rows route SHALL answer the empty page it answers for an unresolvable Output (`items: []`, `total: 0`);
- the filter-capabilities, distinct-values, output-meta, provenance, history and insight panel routes SHALL answer
  the same `404` an unresolvable Output gets;
- the panel list SHALL omit `dataAsOf` and every control's `orphaned` flag for that panel;
- `/api/dashboards/:id/panel-status` SHALL omit that panel's item and SHALL NOT contribute its source names;
- `/api/dashboard-changes` SHALL omit that Output from the dashboard's `outputs` and from its `dataUpdatedAt`;
- a dashboard ask SHALL exclude that Output from its scope, so no tool call can read it.

#### Scenario: A public dashboard does not keep a revoked creator's Output live
- **WHEN** the dashboard has a public grant and B's editor grant is revoked
- **THEN** an anonymous public viewer reading B's panel gets an empty rows page and the unresolvable-Output `404`s

#### Scenario: Share-link holder after revoke
- **WHEN** a share-link holder reads rows, history, insight, output-meta and provenance of the revoked creator's panel
- **THEN** rows is an empty page and each of the others is the unresolvable-Output `404`

#### Scenario: Owner's panel status after revoke
- **WHEN** the owner polls panel-status and dashboard-changes after the revoke
- **THEN** neither response carries the removed panel's item, its Output id or its times

### Requirement: The panel list marks a removed Output panel

The panel list (`GET /api/dashboards/:id/panels`) SHALL carry `outputAccess: "removed"` on an Output panel whose
bound Output is not live, and SHALL omit the field on every other panel. The panel's stored config and layout SHALL be
returned unchanged. The field SHALL be read-time only: ignored on every panel write (create, update, batch) and never
persisted. No response SHALL add a user, owner or grant id.

#### Scenario: A write carrying the marker stores nothing
- **WHEN** a client sends `outputAccess` in a panel create, update or batch update
- **THEN** nothing is stored for it and the next panel list reflects the Output's live standing only

#### Scenario: Removed panel stays in the layout
- **WHEN** the owner lists panels after the revoke
- **THEN** the panel is listed in its stored layout position with `outputAccess: "removed"`

### Requirement: The web app shows the removed state without fetching data

For a panel listed with `outputAccess: "removed"`, the web app SHALL show the panel in place without requesting its
rows, history, insight, output-meta, provenance or filter data from any entry point (the panel card, dashboard-level
meta fetchers, the detail view, fullscreen, the phone panel stack, the public grid and the public stack list), and
the detail view SHALL NOT open for it. The state SHALL persist across writes to that panel that keep its bound Output
until the next panel list read. The dashboard owner and editors SHALL see an "Access removed" state saying the person
who added the panel no longer has access to its data, with rename and delete; the dashboard owner SHALL also be able to
bind the panel to another Output without any request for the removed Output. Fullscreen, duplicate and customize SHALL
NOT be offered. A viewer grantee SHALL see the same "Access removed" state without actions.
A share-link or public viewer SHALL see a generic "unavailable" state that does not mention access or people.

#### Scenario: Viewer sees access removed
- **WHEN** a viewer grantee opens the dashboard after the revoke
- **THEN** the panel shows "Access removed" with no rows and no edit actions

#### Scenario: Share viewer sees unavailable
- **WHEN** a share-link holder opens the shared dashboard after the revoke
- **THEN** the panel shows a generic unavailable state and no request for its data is made
