# HEL-2078: Folders at 390 px: sticky folder header menu, and folders in the phone sheet

## Description

Found while delivering HEL-2035 (folders for sources, pipelines and connectors).

There are two problems on phones:

* **The folder menu is off-screen.** At 390 px, the menu button in a folder's header is outside the visible area, so
  you have to scroll sideways to reach it.
* **The phone sheet has no folders.** It lists items without the folders they are filed in.

## Acceptance Criteria

* At 390 px, the folder header and its menu stay reachable without scrolling sideways on every list page that uses the
  shared folder UI (dashboards, sources, pipelines, connectors). Tap targets follow DESIGN.md §3.
* The phone sheet shows folders the same way the desktop side lists do, or design.md explains why it doesn't.
* Prove it in the running app in both themes at 390 and 1280 px, red-first.

## Driver brief (claims to verify)

* Owner ruling 2026-12-11: part of the polish batch; follows up HEL-2035.
* HEL-2077 (b0c27d808) added shared pipelines to the lists with a "Shared" pill and grantee filing; the phone sheet
  and breadcrumb show "Shared" for them. Phone-sheet folders must show a grantee's own folders only, never the owner's.
* Reproduce both defects in the running app first, at 390 px in both themes, on every list page using the shared folder
  UI; capture the sideways scroll needed to reach the folder menu and the phone sheet without folders (red evidence).
* Desktop at 1280 px must not change: capture before and after.
* Out of scope: HEL-2079 (focus after a move), HEL-2097 (Move to picker opens away from its trigger at 390 px). Do not
  fix them; raise it if this change makes either worse.

## Added scope (owner fold-ins, 2026-12-12, escalation HEL-2078-1797067274279-fc86a3)

### Fold-in 1: Move to picker on sources at 390 px

* At 390 px on `/sources`, opening a row's "Move to" puts the picker on screen: the MovePicker row content is pinned
  inside `.folder-table__pin` like the folder header, so the picker's options are inside the viewport and the table's
  scroll container at the table's scroll position where the user opened it. Proven by a new test of the sources row
  actions at 390 px (none exists today).
* Any other change to picker placement stays out of scope (HEL-2097).

### Fold-in 2: pipelines list on a direct deep link (covers HEL-2095)

HEL-2095 acceptance, adopted verbatim:

* On a direct deep link, the side sheet lists the same pipelines as it does after in-app navigation, including
  pipelines shared with you.
* Red first: a test opens the deep link in a fresh page and fails on the current code.
* Check it in the running app at desktop and 390 px.

Applied to the phone item sheet as well: after a cold deep link to `/pipelines/:id` at 390 px, the pipelines sheet lists
the user's pipelines (own and shared) instead of "Build your first pipeline". The PR states whether HEL-2095 is fully
covered.
