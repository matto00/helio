## ADDED Requirements

### Requirement: Audit history is paged and says what a sort covers
The view SHALL show one server page of events at a time (50, newest first) with a range caption ("1-50 of 120 events") and, when more than one page exists, Previous and Next controls and "Page N of M". A page change SHALL keep the current rows on screen, marked busy, until the next page arrives. A column sort SHALL order only the page shown, because the server pages by time; while a sort other than the default (newest first) is active and more than one page exists, the view SHALL state "Sorted within this page".

#### Scenario: More events than one page holds
- **WHEN** a user has 120 audit events
- **THEN** the view shows the first 50 with the caption "1-50 of 120 events", "Page 1 of 3" and a Next control

#### Scenario: A sort covers the page shown
- **WHEN** the user sorts by the Action column while the history has more than one page
- **THEN** the rows of the current page are ordered by action and the view states "Sorted within this page"

#### Scenario: No note without a second page or a changed sort
- **WHEN** the whole history fits on one page, or no sort other than the default is active
- **THEN** no "Sorted within this page" note is shown

## REMOVED Requirements

### Requirement: First-page truncation is visible, not silent
**Reason**: The history is now paged (Previous and Next, "Page N of M" and a "1-50 of 120 events" range), so it no longer stops at one page.
**Migration**: See "Audit history is paged and says what a sort covers".
