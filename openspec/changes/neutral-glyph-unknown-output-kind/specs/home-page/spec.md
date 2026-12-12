## MODIFIED Requirements

### Requirement: Dashboard shelf

The shelf SHALL show up to four cards: dashboards showing the changed dot first, then by last update, newest first.
Each card SHALL link to the dashboard and show an icon preview of the saved layout (soft blocks, one per story, with the panel-type icon on large blocks, and on an Output panel's large block the glyph of that Output's kind (one distinct glyph per kind, from the panel list's `outputKind`; a neutral glyph, distinct from every Output kind glyph and every panel-type glyph, when the kind is not known: a removed or unbound Output panel, which carries no `outputKind`, or a kind value this build does not know); the plain layout thumbnail of panel boxes while the dashboard's panel list has not loaded), the name, a relative update time and, when changed, a dot with ", changed since your last visit" in its accessible name.
The dot SHALL use the same colour token and rule as HEL-1575's changed tab marker (owner ruling `data-or-edit`: new data
or someone else's edit since your last view, never your own saves) and SHALL clear once the user opens that dashboard.
"Last view" SHALL be a per-dashboard view stamp recorded in server time only for the dashboard the dashboard view
(`/dashboards` or `/dashboards/:id`) actually displays (on display, on switching to it, and on leaving it), never for a
dashboard that is only selected or restored as a tab without being displayed, and never erased by a later recent-visit
record; HEL-1575's tab `lastViewedAt` SHALL NOT be used, because it stamps tabs that were never displayed. "Own write"
SHALL be a per-dashboard stamp taken from every own content-write acknowledgement HEL-1575 records
(`noteOwnDashboardWrite`), whether or not the dashboard has a tab. A shelf card SHALL link to `/dashboards/:id`.
Per-dashboard stamps SHALL be kept for every existing dashboard the user has viewed, independent of the palette's
ten-entry recent list, and dropped when the dashboard no longer exists. A dashboard with no view stamp shows no dot.
An "All N →" link SHALL open `/dashboards`.

#### Scenario: Dot clears after opening
- **WHEN** a shelf dashboard shows the dot and the user opens it, then returns to Home
- **THEN** that card shows no dot

#### Scenario: Dot clears on phone for the already-selected dashboard
- **WHEN** at 375px the changed dashboard is already the selected one and the user opens it from the shelf, then returns
- **THEN** that card shows no dot

#### Scenario: Opening another dashboard keeps a selected dashboard's dot
- **WHEN** dashboard Y is selected (or the active saved tab) and changed, and the user opens X from Home's shelf and
  returns to Home
- **THEN** Y's card still shows the dot and X's does not

#### Scenario: Own edits never mark a dashboard
- **WHEN** at 1280px the user moves a panel on dashboard X, switches to dashboard Y with a plain click (X's tab is
  replaced), then opens Home
- **THEN** X's card shows no dot

#### Scenario: Visiting pipelines does not evict dashboard stamps
- **WHEN** the user views dashboard X, then visits twelve pipelines and sources, and another user then edits X
- **THEN** X's card on Home shows the dot

#### Scenario: Loading Home does not hide a change
- **WHEN** another user edits the user's most recently updated dashboard and the user then loads `/home`
- **THEN** that dashboard's card shows the dot

#### Scenario: Thumbnail from layout
- **WHEN** a dashboard has three panels in its saved large layout and its panel list has not loaded
- **THEN** its card thumbnail shows three boxes in their relative positions

#### Scenario: Icon preview once the panels are known
- **WHEN** the dashboard's panel list has loaded
- **THEN** its card shows an icon preview of the layout, with the panel-type icon on each large block

#### Scenario: Output blocks show their kind
- **WHEN** a shelf dashboard's panel list has loaded with a large `table` Output panel and a large `metric` Output panel
- **THEN** the two blocks carry different glyphs, the table glyph and the metric glyph, legible in light and dark
  themes, and Home makes no request beyond those it made before this change

#### Scenario: Output blocks with no known kind show the neutral glyph
- **WHEN** a shelf dashboard's panel list has loaded with a large removed Output panel (no `outputKind`), a large Output
  panel whose `outputKind` is a value this build does not know, and a large live `chart` Output panel
- **THEN** the removed and unknown-kind blocks carry the neutral glyph, which is not the chart glyph nor any other
  Output kind glyph, the live block carries the chart glyph, and the neutral glyph is legible in light and dark themes
  at 390 px and 1280 px
