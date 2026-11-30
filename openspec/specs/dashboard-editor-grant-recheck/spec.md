# dashboard-editor-grant-recheck Specification

## Purpose
Editor-reachable panel and dashboard-contents writes re-check the caller's dashboard edit access inside their own transaction and refuse with the route's existing answer, writing nothing.

## Requirements

### Requirement: Panel and dashboard-contents writes re-check dashboard edit access inside the write
These routes SHALL write only when the caller is, inside the write's own transaction, the dashboard's owner or the grantee of an `editor` grant on it:

- `PATCH /api/panels/:id`
- `DELETE /api/panels/:id`
- `POST /api/panels/:id/duplicate`
- `POST /api/panels/updateBatch`
- `POST /api/panels/batch`
- `PUT /api/dashboards/:id/contents`

The dashboard is the target panel's dashboard, or the dashboard named by the request. The check SHALL run after any row lock the write already takes and before the write's first row change.

A write that fails the check SHALL change no row: no panel, no layout, no `last_updated`, and no audit event. It SHALL answer exactly what the route's own admission check answers to the same caller once the grant change has landed:

- `403` with the view-only message when the caller now holds a `viewer` grant;
- the route's existing `404` (same status and body) otherwise.

Non-race behaviour SHALL be unchanged: an owner, or an editor whose grant is unchanged, gets the same response and stored rows as before.

#### Scenario: Editor grant revoked between admission and write
- **WHEN** an `editor` grantee sends one of the listed writes, the request passes the route's admission check, and the grant is deleted before the write's transaction checks it
- **THEN** the response is the route's existing `404`, with the same body the route gives that caller when the revoke lands first
- **AND** no panel, layout or dashboard row is changed

#### Scenario: Editor grant downgraded to viewer between admission and write
- **WHEN** an `editor` grantee sends one of the listed writes, passes admission, and the grant is changed to `viewer` before the write's transaction checks it
- **THEN** the response is `403` with the view-only message
- **AND** no panel, layout or dashboard row is changed

#### Scenario: A refused panel PATCH writes none of its fields
- **WHEN** an editor's `PATCH /api/panels/:id` carries a title, an appearance and a config change, and the grant is revoked between admission and the write
- **THEN** none of the three fields is stored

#### Scenario: Owner and current editor are unaffected
- **WHEN** the dashboard owner, or an `editor` whose grant is unchanged, sends one of the listed writes
- **THEN** the response and the stored rows are the same as before this change

#### Scenario: Patch-set edits inherit the check
- **WHEN** a patch-set apply, rollback or undo updates or deletes a panel on a dashboard whose grant was revoked between that edit's admission and its write
- **THEN** that edit is refused like the direct route, and nothing is written for it
