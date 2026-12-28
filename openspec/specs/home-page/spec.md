# home-page Specification

## Purpose
The Home page at `/home`: where a signed-in user sees which dashboards changed and what their pipelines ran, failed and
will run next, with plain-language copy and a quiet, accent-disciplined layout.

## Requirements

### Requirement: Home is the app home and loads in one summary call

`/home` SHALL render the Home page inside the app shell, with no context list (rail only, the saved collapsed state
unchanged). On load the Home page SHALL add exactly one request of its own, `GET /api/home-summary`, and reuse the
dashboards list the shell already loads; neither the page nor the shell SHALL issue a request scoped to a single
pipeline on `/home`. Loading `/home` SHALL NOT record a dashboard view (see the shelf requirement). It SHALL refetch the summary when the tab becomes
visible again and once after a Retry or Run now.

#### Scenario: Network log on load
- **WHEN** a user with 3 pipelines and 4 dashboards opens `/home`
- **THEN** the network log shows one `/api/home-summary` request and no `/api/pipelines/<id>/...` request

### Requirement: Opening line

The page SHALL show a mono eyebrow with the local weekday, date and time (for example `TUE · OCT 13 · 09:12`) and one
summary sentence built from templates over the summary and change data (number words for one to nine), naming changed
dashboards, failed runs and stuck or missed runs, and ending "everything else is quiet" when anything was named, or a
quiet sentence when nothing was. No language model SHALL be called.

#### Scenario: Changes and a failure
- **WHEN** two shelf dashboards show the changed dot and one pipeline has an unresolved failed item
- **THEN** the sentence reads "Two dashboards changed since your last visit. One run failed, everything else is quiet."

#### Scenario: Nothing happened
- **WHEN** nothing changed and nothing failed, stalled or was missed
- **THEN** the sentence states plainly that all is quiet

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

### Requirement: Pipeline run timeline

The timeline SHALL show one row per returned pipeline over the 24h window plus the 6h horizon, with hour labels, a
"now" line, and one mark per run or upcoming fire. Status SHALL be distinguishable by shape as well as colour:
succeeded a filled circle, failed a filled diamond, queued or running a ring with a centre dot, scheduled a hollow ring,
with a legend that shows the shapes. Every mark SHALL be keyboard-reachable (arrow keys move between marks within and
across rows) with an accessible label naming the pipeline, status and local time, SHALL show the run's details on
hover and on focus, and a run mark SHALL open `/pipelines/:id` on click or Enter. On a coarse pointer (any width) and in the phone layout each pipeline row SHALL be a single control of at least 44px height, labelled with the pipeline name, its
run and failure counts and its next fire, showing a non-interactive strip of the marks; activating it SHALL expand a
list of that pipeline's runs and fires, newest first, each row at least 44px high with status (shape and text), time,
and error, linking to `/pipelines/:id`. When more pipelines were active than shown, a "+N more" link SHALL open
`/pipelines`.

#### Scenario: Keyboard access
- **WHEN** focus enters the timeline and the user presses Right Arrow
- **THEN** focus moves to the next mark and its label and details are announced

#### Scenario: Tablet touch uses rows
- **WHEN** the page renders at 820px with a coarse pointer
- **THEN** each pipeline is one row control at least 44px high and no individual mark is a tap target

#### Scenario: Phone reads a failed run's error
- **WHEN** at 375px the user taps a pipeline row whose last run failed
- **THEN** the expanded list shows that run as failed with its error text and a link to the pipeline

#### Scenario: Not hue alone
- **WHEN** the page is rendered in grayscale
- **THEN** succeeded, failed, in-progress and scheduled marks remain distinguishable by shape

### Requirement: Needs attention and Retry

Needs attention SHALL list the summary's attention items with pipeline name, a plain-language reason (the run's error
for a failed run), the time, an Open link to `/pipelines/:id`; an unresolved failed item SHALL offer Retry and a missed item Run now, each
submitting one real run through `POST /api/pipelines/:id/run` (subject to the HEL-505 guards). When the item's pipeline
has a `queued` or `running` run in the summary, Retry and Run now SHALL be replaced by a non-interactive "Running now"
status, so Home never starts a second concurrent run. A stuck item SHALL offer
Open only (it may still be running; a second submit would run concurrently). A `429` SHALL be reported in plain
language with the Retry-After wait; the button SHALL be disabled while pending. Resolved failures SHALL appear after
unresolved ones, marked as resolved, with no Retry.

#### Scenario: Retry a failed run
- **WHEN** the user presses Retry on a failed item
- **THEN** one run is submitted for that pipeline and the summary refreshes

#### Scenario: No retry while a run is in flight
- **WHEN** a pipeline has an unresolved failed item and a run that started 2 minutes ago is `running`
- **THEN** the item shows "Running now" and no Retry button, also when that pipeline is not among the timeline's rows

#### Scenario: Stuck run cannot be resubmitted from Home
- **WHEN** a stuck item is shown
- **THEN** it offers Open and no Retry

#### Scenario: Guard rejects
- **WHEN** the submit returns `429` with `Retry-After: 15`
- **THEN** the item says the run was not started and to try again in 15 seconds

### Requirement: Up next

Up next SHALL list the summary's soonest fires with mono local time and pipeline name, each linking to the pipeline.

#### Scenario: Scheduled pipelines listed
- **WHEN** the user has two enabled schedules
- **THEN** Up next lists both, soonest first

### Requirement: Designed states for a new user, loading and failure

With no dashboards, the shelf area SHALL render the existing first-run drop zone (see `first-run-dashboard-build`),
unchanged, so a new user can build a first dashboard from Home without an extra step. Its "Set up step by step" action
SHALL open `/dashboards` with the step-by-step checklist shown, exactly as choosing it on `/dashboards` does.
With no pipelines, the timeline, Needs attention and Up next SHALL show plain-language empty states, with a link to
Data Pipelines. Loading SHALL show skeletons of the final layout; a failed summary SHALL show an error with a retry,
while the shelf still renders from the dashboards list. The page SHALL render without horizontal scroll at 1280, 820,
768 and 375px in light and dark themes.

#### Scenario: Step by step from Home
- **WHEN** a zero-dashboard user chooses "Set up step by step" on Home
- **THEN** the app opens `/dashboards` showing the three-step checklist

#### Scenario: Brand-new user
- **WHEN** a newly registered user signs in
- **THEN** they land on `/home` and see the first-run drop zone and the timeline, attention and up-next empty states with no error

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
CI-like font set. The swap is asserted by the e2e at a sample of the listed widths, in one theme, as well as recorded in its evidence; the measured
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

### Requirement: Preview glyphs stay inside their blocks

A glyph in a Home shelf card's icon preview SHALL be drawn only when its block's rendered fill is large enough for that
glyph's ink in each axis: at least 9.5 px in an axis where the glyph's ink spans 2..22 of lucide's 24-unit grid, and at
least 11 px in an axis where it spans 1..23; otherwise that block SHALL show no glyph. A drawn glyph's visible ink,
stroke included, SHALL lie inside its block. A drawn glyph SHALL keep its standard 16 px size at every viewport width;
it SHALL NOT be scaled down.

#### Scenario: Thin story blocks on a phone
- **WHEN** Home is shown at 390 px wide, in light or dark theme, for a dashboard whose 14-row preview has an eligible
  2-row block with a markdown Output glyph, an eligible 3-row block with a metric Output glyph, an eligible 3-row block
  with a markdown Output glyph and an eligible 3-row block with an insight Output glyph
- **THEN** the 2-row block and the 3-row insight block show no glyph, the 3-row metric and markdown blocks show their
  glyphs, and every glyph that is drawn is 16 px with its ink inside its block

#### Scenario: Desktop previews unchanged at 1280 px
- **WHEN** Home is shown at 1280 px wide, in light or dark theme, for the same dashboard
- **THEN** every block that carried a glyph before this change still carries it, each glyph is 16 px with its ink
  inside its block, and the preview renders as it did before this change

### Requirement: Preview glyph ink classes are re-checked against the installed icon package

The per-axis ink class of every glyph the Home shelf card's icon preview can draw (narrow: ink within 2..22 of
lucide's 24-unit grid; wide: ink within 1..23 but reaching past 2..22) SHALL be re-derived, on every CI run, from the
icon shapes of the lucide-react version actually installed, with the ink taken as each glyph's geometry plus half its
stroke width. The CI run SHALL fail when a glyph's derived class on either axis differs from the class the preview
applies to it, and SHALL fail when a glyph's ink reaches outside 1..23 on either axis. This check SHALL run in the CI
job that runs for dependency-update pull requests, so an icon package upgrade that moves a glyph's ink across a band
cannot pass CI unchanged. Because geometry plus half the stroke width is the ink only for round line caps and round
line joins, the check SHALL fail when any drawn shape's effective line cap or line join is not round (a shape's own
attribute overriding the one on its `<svg>`; absent on both counts as the SVG initial value, which is not round).
Every refusal the check raises while measuring a glyph (an unexpected grid, a shape with its own stroke width, a
non-round cap or join, or a shape it cannot measure) SHALL name that glyph.

#### Scenario: An upgrade leaves every glyph in its band
- **WHEN** CI runs with an installed lucide-react whose drawn glyphs keep their recorded per-axis bands
- **THEN** the ink check passes

#### Scenario: An upgrade moves a glyph's ink across a band
- **WHEN** a drawn glyph's ink on one axis moves from within 2..22 to reaching 1 or 23, or from reaching 1..23 back
  within 2..22, and its class in the preview is unchanged
- **THEN** the ink check fails and names the glyph, the axis, its measured ink and the class it expected

#### Scenario: An upgrade makes a glyph's ink wider than any band
- **WHEN** a drawn glyph's ink reaches outside 1..23 on either axis
- **THEN** the ink check fails and names the glyph and axis

#### Scenario: A glyph is refused before it is measured
- **WHEN** a drawn glyph is not on lucide's 24-unit grid, or one of its shapes sets its own stroke width
- **THEN** the ink check fails with a message that names the glyph

#### Scenario: A glyph's line caps or joins are not round
- **WHEN** a drawn glyph's line cap or line join is not round, whether set on its `<svg>`, overridden on a shape, or
  absent everywhere
- **THEN** the ink check fails and names the glyph and the attribute
