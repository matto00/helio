# HEL-2323: REST sign-in: show the return address in the edit dialog, and three small leftovers (with HEL-2282)

## Description

This run delivers two tickets in one PR: HEL-2323 and HEL-2282. Both texts are below, as copied from Linear.

## HEL-2323 (Medium, Follow-up, Bug): REST sign-in: show the return address in the edit dialog, and three small leftovers

Small points the HEL-2275 lane reported after its merge. Check each one first.

* The edit dialog of a connector with OAuth 2.0 sign-in doesn't show the return address. An owner whose connector was prepared by an agent sees it only on the completion page, and needs it to register the app with their provider.
* "Sign in" in the edit dialog drops a name the user changed but hasn't saved.
* A failed session lookup on the REST sign-in callback is logged as "Google Sheets callback".
* `CONTRIBUTING.md`'s list for a new table doesn't mention the seed row that the dev-data teardown self-test needs for a table that belongs to a user. Without it, CI's `frontend` job fails.

**Done when**

* The edit dialog shows the return address and lets the user copy it.
* "Sign in" keeps the unsaved name, or saves it first.
* The log line names the right callback.
* The list in `CONTRIBUTING.md` has the seed row.

origin_kind: followup
origin_ticket: HEL-2275

## HEL-2282 (Medium, Follow-up): Replace credential: small loose ends after HEL-2274

Found by the HEL-2274 lane while it built "ask for the credential again when a Connector moves". Nothing wrong is written in any of these cases.

* For a bare IPv4 address with a leading zero, "Replace credential" names a different address than the server uses. The fix is small, in `connectorOrigin.ts`.
* If a Connector was meanwhile moved to the very address typed in the edit form, a second Save says "updated" without saving the typed credential. Found by reading the code.
* The edit form of a pending Connector still offers "Replace credential", which the server refuses.
* In the "Replace credential" dialog, the message sits directly under the hint with no space between them.

**Done when** each point is fixed with a test, and the dialog is checked in both themes at 1280 and 390 px.

origin_kind: followup
origin_ticket: HEL-2274
