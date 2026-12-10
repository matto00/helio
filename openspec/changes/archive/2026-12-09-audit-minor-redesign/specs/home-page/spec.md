## ADDED Requirements

### Requirement: Key numbers strip
Above the shelf, Home SHALL show up to six key numbers: the headline value of the metric Outputs on the shelf dashboards, in shelf order then reading order, one per Output. Each SHALL show the panel's title (or the Output's name), the value, its change against a baseline, a tiny sparkline when the history has at least two distinct values, and the source dashboard's name, and SHALL link to that dashboard. The change SHALL use the server's compare window when the Output configures one, and otherwise the previous recorded run. It SHALL read as text and a shape ("▲ 4.2%", "▼ 1%") in neutral ink, never red or green; "No change" only when the value did not move (within 0.05%), and "First reading" when there is no earlier value. A metric with no stored value SHALL be skipped, and the strip SHALL render nothing when there is nothing to show, so a new or quiet account is unchanged. It reads each shelf dashboard's panels and Outputs lazily after the page paints and never blocks the page. It SHALL show no placeholder while loading, so an account with no key numbers never moves. For an account that has key numbers, the strip arrives after the page paints and the shelf and the run timeline MAY move down, once, by the strip's rendered height plus the one row gap that comes with its grid row (135px at 375px wide, 143px at 1280px), and nothing else moves: an owner-approved exception to the "Timeline does not move on load" rule (owner ruling of 2026-12-09, recorded in the change's ticket.md, Owner Rulings).

#### Scenario: A real change is shown
- **WHEN** a shelf dashboard's metric Output has a history whose newest value is 1100 and previous run's value is 1000
- **THEN** its key number reads "▲ 10%" against the previous run

#### Scenario: No change only when flat
- **WHEN** the newest and previous values are equal
- **THEN** the key number reads "No change"

#### Scenario: Nothing to show
- **WHEN** no shelf dashboard has a metric Output with a stored value
- **THEN** the strip renders nothing

#### Scenario: Arrival moves the page by the strip's footprint, once
- **WHEN** a user with four dashboards, a pipeline and a metric Output on a shelf dashboard opens `/home` cold, at 375 or 1280px wide, light or dark
- **THEN** the shelf and the run timeline card move down by exactly the strip's footprint, its rendered height plus the one row gap that comes with its grid row (within 1px), once when it arrives, and nothing else moves, before or after it has settled

#### Scenario: No key numbers, no movement
- **WHEN** a user with no metric Output on a shelf dashboard opens `/home` cold
- **THEN** the strip renders nothing, at any point, and the shelf and timeline do not move (0px)

### Requirement: Recently changed feed
Home SHALL show a "Recently changed" feed of what moved in the last seven days, newest first, at most six entries: a metric Output's new high or low, new pipeline data on a shelf dashboard, and an edit to one (one entry per dashboard per kind, one per Output). Each entry SHALL link to its dashboard and show a relative time. It SHALL sit at the top of the side column, above Needs attention and Up next, and render nothing when there is nothing to list.

#### Scenario: Feed lists recent changes
- **WHEN** a shelf dashboard received new pipeline data two hours ago
- **THEN** the feed lists it with a link to the dashboard and the relative time

#### Scenario: Nothing to list
- **WHEN** nothing changed in the last seven days
- **THEN** the "Recently changed" section is not rendered

## MODIFIED Requirements

### Requirement: Dashboard shelf

The shelf SHALL show up to four cards: dashboards showing the changed dot first, then by last update, newest first.
Each card SHALL link to the dashboard and show an icon preview of the saved layout (soft blocks, one per story, with the panel-type icon on large blocks; the plain layout thumbnail of panel boxes while the dashboard's panel list has not loaded), the name, a relative update time and, when changed, a dot with ", changed since your last visit" in its accessible name.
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

### Requirement: Phone layout keeps the run timeline in the first viewport

In the phone layout (viewport width ≤430px) the dashboard shelf SHALL lay its cards out in two columns (up to four
cards in two rows), never one card per row, so that with four dashboards the top edge of the 24h pipeline-run timeline
SHALL be above the top edge of the phone bottom nav on first load (no scrolling) at 375×800 and 430×800 in both light
and dark themes. The shelf's loading skeleton SHALL use the same two-column arrangement, with card placeholders sized to the loaded
cards' thumbnail aspect ratio (within a few px of a loaded card's height). The page SHALL render without
horizontal scroll at 430px as well as at the widths the designed-states requirement lists.

Once the web fonts have loaded, from Home's loading skeletons to its settled state, neither the pipeline-run timeline card's top edge nor
the top of its content (the loading skeleton, then the timeline) SHALL move (0px, measured) at phone widths and at
desktop width, in light and dark themes, in either order in which the dashboards list and the home summary resolve,
for a user with dashboards, pipelines and the default opening sentence ("All quiet: …"): the shelf heading SHALL be the same height in
every state, the shelf's skeleton cards SHALL be the same height as the loaded cards, the timeline card's heading SHALL
show the status legend while loading, and the opening line's placeholder SHALL be the default opening sentence itself, hidden, so it is the height of that
sentence at every width and under every type style (the default sentence, "All quiet: nothing failed or needs you.", is one line in Sans at every measured width from 375px; under a wider face it wraps and
the placeholder wraps likewise; measured 0px in Sans, Serif and Mono at 375×667 and 1280×900). When the loaded opening sentence has a different number
of lines from the default at that width, the timeline MAY move by the
height of the line difference only; when the loaded summary has no pipelines, the legend MAY disappear. Every Home
section-head link SHALL keep a touch target of at least 44×44px on a coarse pointer or at ≤768px, without growing its
heading's height. For a user with dashboards, Home's settled layout at desktop width (1280px, fine pointer) SHALL be
unchanged by these rules; with zero dashboards the shelf heading MAY be up to the link's line-box difference taller.
On a short phone (375×667) in light and dark, the pipeline-run timeline's heading and the top of its first row SHALL be
visible above the bottom nav's top edge on first load without scrolling; the rest of the timeline is reached by scrolling
(owner ruling: item 2 accepted as is, no short-phone layout change).
On a cold load (before the web fonts arrive) the page renders in metric-matched fallback faces, so when the
heading and mono fonts arrive the runs card top SHALL move by at most 4px at 375, 430, 480, 540, 620, 1024 and 1280px
wide, in light and dark themes, under the CI-like font set (Ubuntu noble with Liberation and DejaVu installed, as on CI's
e2e legs) and with DejaVu as the only fallback; at those widths the hidden default sentence SHALL have the same line
count in the fallback as in the web font. The same bound (at most 4px) SHALL hold under the CI-like font set and with DejaVu
as the only fallback at every width from 605 to 613px and at 1440px, light and dark. In the Sans type style, from 37.8125em wide (605px at a 16px default font size, the width where the previous, longer default sentence first fit one line; the current default sentence is one line from 375px, and the rule is kept) upward, the hidden loading placeholder SHALL be held to one line (`white-space: nowrap`), because the fallback faces render the default sentence a whole pixel wider than the web font and a size-adjust cannot close that; the real opening sentence is not changed. Across every viewport width from 320 to 1300px the placeholder SHALL have the same height in each fallback face as in the web font. The opening sentence's and its placeholder's maximum width SHALL
be a font-independent measure (in `em`, per type style) equal to the web font's own `40ch` for that style, so the cap
does not change when the web font replaces the fallback, and with the web fonts loaded the settled sentence wraps as it
did with a `40ch` cap. When the summary data has settled before the web fonts arrive, the run timeline card's top edge
SHALL move by at most 4px when they arrive, at 1024, 1280 and 1440px wide, in light and dark themes, under the
CI-like font set. The swap is asserted by the e2e at the listed widths as well as recorded in its evidence; the measured
numbers, base versus each change, are in the HEL-1678 and HEL-1737 changes' evidence.
Under a larger browser default font size (Home is sized in rem) Home SHALL render without horizontal scroll at
375px and 1280px, and the 0px-after-fonts-load rule above SHALL hold.

#### Scenario: Timeline visible at 375px
- **WHEN** a user with four dashboards and at least one pipeline opens `/home` at 375×800, in light or dark theme
- **THEN** the shelf shows its four cards as two rows of two, and the run timeline's top edge is above the bottom nav's top edge without scrolling

#### Scenario: Timeline visible at 430px
- **WHEN** the same user opens `/home` at 430×800, in light or dark theme
- **THEN** the shelf shows two rows of two cards, the run timeline's top edge is above the bottom nav's top edge, and the document does not scroll horizontally

#### Scenario: Timeline does not move on load
- **WHEN** a user with four dashboards, at least one pipeline and the default opening sentence opens `/home` while the dashboards list and the home summary are still loading, at 375×667, 375×812, 430×932, 480×900, 540×900, 620×900, 1024×900 or 1280×900, in light or dark theme, with the two responses arriving in either order
- **THEN** neither the run timeline card's top edge nor the top of its content moves (0px) at any point between the loading state and the settled state with the "All N" link shown; this holds for an account with no key numbers, and an account that has them moves by the key numbers strip's rendered height plus the one row gap that comes with its grid row, once, when it arrives (owner-approved exception, ruling of 2026-12-09)

#### Scenario: A longer opening sentence moves the timeline by its extra line only
- **WHEN** a user's loaded opening sentence is three lines at 375px (two more than the one-line default there)
- **THEN** the timeline's content moves by two sentence lines and by nothing else

#### Scenario: Timeline heading and first row start above the nav on a short phone
- **WHEN** a user with four dashboards and at least one pipeline opens `/home` at 375×667, in light or dark theme
- **THEN** the bottom of `#home-runs-heading` and the top of the first `.tl-disc__head` are above the bottom nav's top edge without scrolling, and the rest of the timeline is reached by scrolling

#### Scenario: Section-head link keeps its touch target
- **WHEN** Home renders on a coarse pointer or at ≤768px wide
- **THEN** the "All N" shelf link and the "+N more" runs link each have a hit region of at least 44×44px

#### Scenario: Cold-load web-font swap is bounded
- **WHEN** a user with four dashboards, at least one pipeline and the default opening sentence opens `/home` on a cold load at 375, 430, 480, 540, 605 to 613, 620, 1024, 1280 or 1440px wide, in light or dark theme, under the CI-like font set (Liberation and DejaVu installed) or with DejaVu as the only fallback
- **THEN** the run timeline card's top edge moves by at most 4px between the first frame rendered in the fallback faces and the frame after the web fonts have loaded

#### Scenario: Larger browser default font size
- **WHEN** the browser's default font size is larger than 16px and the user opens `/home` at 375×812 or 1280×900, in light or dark theme
- **THEN** Home's text is rendered larger than at the default size, the document does not scroll horizontally, and the run timeline card does not move once the web fonts have loaded

#### Scenario: Data before the web font does not reflow the sentence
- **WHEN** a user with four dashboards, at least one pipeline and the default opening sentence opens `/home` on a cold load at 1024, 1280 or 1440px wide, in light or dark theme, under the CI-like font set, and the dashboards list and home summary settle before the web fonts arrive
- **THEN** the run timeline card's top edge moves by at most 4px when the web fonts arrive, and the opening sentence keeps its line count

#### Scenario: The settled measure equals the web font's 40ch
- **WHEN** Home has settled with the web fonts loaded at 1280x900, under the Sans, Serif or Mono type style
- **THEN** the opening sentence's computed maximum width equals that style's web font `40ch` within 0.5px, and a long sentence keeps its line count

Known accepted residual (not a requirement): In data-first order (dashboards list and summary arriving before the web fonts), Sans, light and dark, the run timeline moves per fallback face as follows. Liberation-matched face (CI-like font set), 605-613px: the change moves it twice (the one-line placeholder, then the two-line fallback sentence, +30px, then the one-line web-font sentence, -30px) where base moved once; the first move is added by the placeholder rule. DejaVu-matched face (DejaVu only), 606-613px: the change does not move it (0px) where base moved it twice (placeholder one line, fallback sentence two lines, web-font sentence one line). At 605px the change moves it twice where base moved once (the placeholder rule adds the first move, as in the Liberation case). The fonts-first cold load moves 0px at every width. The owner accepted this as it behaves (rulings accept-residual-with-followup and accept-double-shift-and-document); it is tracked by follow-up HEL-1748 and is not asserted.

### Requirement: Opening line placeholder shows one skeleton bar per line

While the home summary is loading, the opening line's placeholder (the hidden default sentence) SHALL show one skeleton bar per rendered line of that hidden sentence, each bar spanning that line's text, at every viewport width and in every type style, in light and dark themes, so that wherever the default sentence wraps (for example in the Mono type style at 500px) it shows one bar per line and never a single bar centred across several lines. The bars SHALL use the shared skeleton look (the same surface tokens, corner radius and shimmer as the other skeletons), each bar about as thick as the existing single bar (0.8 of the sentence's font size) with a visible gap of at least 8px between consecutive bars and SHALL follow the shared skeleton's reduced-motion and motion-off behaviour (no shimmer, a flat fill). The bars SHALL NOT change the placeholder's size or wrapping, so the placeholder stays the height of the default sentence at every width; the sentence text itself SHALL NOT be visible and SHALL stay hidden from assistive technology.

#### Scenario: Two lines, two bars
- **WHEN** a user opens Home at 500px in the Mono type style, where the default sentence wraps to two lines, light or dark, and the summary has not arrived
- **THEN** the placeholder shows two skeleton bars, one on each line of the hidden default sentence, and no bar spans both lines

#### Scenario: Bars do not merge
- **WHEN** the placeholder shows two or more bars
- **THEN** consecutive bars are separated by a visible gap of at least 8px and each bar has rounded ends

#### Scenario: One line, one bar
- **WHEN** the hidden default sentence is one line (Sans from 431px wide)
- **THEN** the placeholder shows exactly one skeleton bar

#### Scenario: Reduced motion
- **WHEN** the user prefers reduced motion (or has set motion to Off) and the placeholder is shown
- **THEN** the bars do not shimmer and show the shared skeleton's flat fill

#### Scenario: Layout unchanged
- **WHEN** the summary arrives with the default opening sentence
- **THEN** the run timeline card does not move (0px), as before this change
