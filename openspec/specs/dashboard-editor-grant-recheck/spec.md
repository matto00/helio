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

### Requirement: Dashboard field writes and form submits re-check dashboard edit access inside the write
These routes SHALL write only when the caller is, inside the write's own transaction, the dashboard's owner or the grantee of an `editor` grant on it:

- `PATCH /api/dashboards/:id` and `POST /api/dashboards/:id/update`
- `POST /api/dashboards/:id/auto-layout`
- `POST /api/panels/:id/submit` (JSON and file-attached), for the form panel's dashboard

The check SHALL read the grant without depending on the row visibility of the database context the write runs in (the dashboard owner's for the field writes, the form owner's for a submit). It SHALL run after any row lock the write already takes and before the write's first row change. A dashboard field write that retries its layout compare-and-set SHALL re-run the check in every attempt.

A write that fails the check SHALL change no row (no dashboard field, layout, `layout_version`, `last_updated`, dataset row or submit key), record no audit event and arm no auto-run. It SHALL answer exactly what the route's own admission answers to the same caller once the grant change has landed:

- `403` with the view-only message when the caller now holds a `viewer` grant;
- the route's existing `404` (same status and body) otherwise.

Non-race behaviour SHALL be unchanged: an owner, or an editor whose grant is unchanged, gets the same response and stored rows as before.

#### Scenario: Editor grant revoked between admission and a dashboard field write
- **WHEN** an `editor` grantee sends a dashboard PATCH, `/update` or auto-layout request, passes admission, and the grant is deleted before the write's transaction checks it
- **THEN** the response is `404` with the body the route gives that caller when the revoke lands first
- **AND** the dashboard's name, appearance, layout, `layout_version` and `last_updated` are unchanged

#### Scenario: Editor grant downgraded to viewer between admission and a write
- **WHEN** an `editor` grantee sends one of the listed writes, passes admission, and the grant is changed to `viewer` before the write's transaction checks it
- **THEN** the response is `403` with the view-only message
- **AND** nothing is written

#### Scenario: A layout retry re-checks the grant
- **WHEN** an editor's layout write without `expectedLayoutVersion` misses its first compare-and-set, and the grant is revoked before the retry
- **THEN** the retry is refused with the route's `404` and nothing is written

#### Scenario: Form submit revoked between admission and append
- **WHEN** an `editor` grantee submits a form panel, passes admission, and the grant is deleted while the append holds the dataset lock and before it checks the grant
- **THEN** no dataset row and no submit key is stored, no auto-run is armed, and the response is the route's existing `404`
- **AND** a file-attached submit's stored objects are removed as for any refused append

#### Scenario: Form submit by a second editor on an editor-owned form
- **WHEN** a dashboard has two `editor` grantees, one owns a form panel bound to their own dataset, and the other (grant unchanged) submits it with row security enforced
- **THEN** the row is appended as before this change

#### Scenario: Owner and current editor are unaffected
- **WHEN** the dashboard owner, or an `editor` whose grant is unchanged, sends one of the listed writes
- **THEN** the response and the stored rows are the same as before this change

#### Scenario: Form submit racing a dashboard delete
- **WHEN** a form submit (the dashboard owner's or an editor's, JSON, keyed or file-attached) passes admission and the dashboard is deleted before the append checks the grant
- **THEN** the response is `404` `Panel not found` (the panel is deleted with its dashboard) and nothing is written
- **AND** this replaces the answer before the change, `201` with an appended row (or `500` for a keyed submit), which is a race-only change
