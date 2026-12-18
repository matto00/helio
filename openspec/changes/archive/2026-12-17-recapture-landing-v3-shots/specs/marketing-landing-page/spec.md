## MODIFIED Requirements

### Requirement: Product images are real, labelled captures
Every product image on the landing page SHALL be a capture of real Helio rendering, in light and dark variants. The
captures SHALL be produced by a checked-in, re-runnable script against a local backend and dev server. The
captured layouts are panel rectangles that the same script measures and writes. The page SHALL label example
dashboards as example data. The news board's photos SHALL be blurred, and its frame SHALL list its sources. No
hand-drawn dashboard markup SHALL ship. The committed captures SHALL show the app shell the app currently has
(the DESIGN.md §9 rail and tab bar), and the OG image SHALL be cut from one of those captures. The capture script SHALL
measure exactly four panel rectangles in every capture, light and dark, before requiring all of them to agree within
1px. A committed test SHALL check the rectangle file against the committed captures' pixels: it SHALL find exactly four
rectangles before any comparison, and SHALL fail when panel content lies outside every rectangle or a rectangle holds
no panel content.

#### Scenario: Recapture
- **WHEN** a developer runs the capture script against local servers
- **THEN** it rebuilds the six dashboards, writes light and dark captures, the panel-rectangle file and the OG image,
  and refuses to save any capture whose page is not the expected dashboard

#### Scenario: Captures show the current shell
- **WHEN** the capture script runs against current `main`
- **THEN** every capture shows the rail and the tab bar, not the pre-v3 sidebar

#### Scenario: The capture run measures every capture
- **WHEN** the capture script measures the twelve captures
- **THEN** it fails unless each yields exactly four rectangles inside the 1440x720 viewport, and all twelve agree within
  1px

#### Scenario: Rectangles match every committed capture
- **WHEN** the committed rectangle test runs
- **THEN** it passes only if `rects.json` holds four rectangles, all panel content in each of the twelve captures lies
  within a rectangle grown by 4 CSS px, and every rectangle's title band holds panel content

#### Scenario: Rectangle test fails on a wrong file
- **WHEN** one `rects.json` rectangle is deleted, shifted 30 CSS px, or shrunk 40 CSS px on every side
- **THEN** the rectangle test fails and names the capture (case and theme), the rectangle index and the assertion
