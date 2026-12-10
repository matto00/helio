# refinement-chat-surface Specification

## Purpose
The in-app entry point for conversationally refining the currently-open dashboard — a chat dialog
(the ask's dialog on desktop, its bottom sheet on phone) that turns a message into a previewed, reviewable patch set on the existing `/patch-sets/review`
route, without writing anything until the user explicitly accepts.

## Requirements

### Requirement: The refinement drawer SHALL target the currently-open dashboard
The "Refine with AI" dialog SHALL send `target: {kind: "dashboard", id: <selectedDashboardId>}` on every turn, taking
that dashboard id from the app's already-selected dashboard, never a user-typed id.

#### Scenario: A refinement message targets the open dashboard
- **WHEN** a user submits a message in the "Refine with AI" dialog while dashboard `D` is open
- **THEN** the request sent to `POST /api/refinements` has `target.id` equal to `D`'s id

### Requirement: A successful turn SHALL hand off to the existing patch-set review UI on explicit action only
The "Refine with AI" dialog SHALL NOT automatically navigate on a turn's completion — navigation to
`/patch-sets/review`, with `location.state.patchSet` set to the returned patch set, SHALL happen only
when the user explicitly activates "Review & apply."

#### Scenario: A completed turn keeps the drawer open for a follow-up
- **WHEN** a refinement turn completes with a valid `PatchSet`
- **THEN** the dialog appends the turn to the visible thread and stays open, ready for a follow-up
  message, rather than navigating away automatically

#### Scenario: Review & apply hands off the latest patch set unchanged
- **WHEN** the user activates "Review & apply" at any point in a refinement conversation
- **THEN** the app navigates to `/patch-sets/review` with `location.state.patchSet` set to the most
  recently returned patch set, and nothing has been written to any resource before this navigation

### Requirement: Nothing is written until the user accepts in patch-set review
No resource a returned patch set references SHALL be modified between a successful
`POST /api/refinements` response and the user's explicit Accept on `/patch-sets/review`.

#### Scenario: Closing the drawer or the review page without accepting leaves everything unchanged
- **WHEN** a user receives a refinement turn's patch set and closes the "Refine with AI" dialog or the review page
  without clicking Accept
- **THEN** every resource named in that patch set is byte-for-byte unchanged in the database

### Requirement: A chart-create with an implied Output does not mistarget a follow-up edit
When a refinement turn creates a chart implying a new Output, a subsequent follow-up edit turn in
the same conversation SHALL target that newly-created Output/panel, not an unrelated pre-existing
one (re-verification of HEL-670 against the Outputs model).

#### Scenario: A follow-up edit after an implied-Output chart-create targets the right panel
- **WHEN** a refinement turn creates a chart with an implied Output, and the next turn is a
  follow-up edit referring to "the chart I just made"
- **THEN** the edit targets the panel just created for that Output, not any other panel on the
  dashboard

### Requirement: Refine with AI opens in the ask's dialog presentation
"Refine with AI" SHALL open in the same presentation as "Ask about this panel": a centred modal dialog of the ask's
width above 768 px and the swipe-dismissable bottom sheet at or below 768 px, titled "Refine with AI". No side drawer
SHALL open. The dialog SHALL follow the ask's order and states: a labelled message field whose visible label is its
accessible name, with a primary submit button; a pending state that shows a spinner in the submit button and
announces through a status live region; the result (the conversation thread, oldest turn first, and "Review & apply"
whenever a patch set exists and no turn is pending) below the form; and an error shown as a banner below the result,
whose retry re-sends the last message (no retry for an invalid-proposal error; "Start a new conversation" when the
conversation's budget is exhausted). Escape, the close button and the backdrop SHALL close it, and focus SHALL return
to the control that opened it (the "Dashboard actions" menu trigger when the opener was a menu item). Closing and
reopening the dialog on the same dashboard SHALL keep the conversation thread.

#### Scenario: Desktop opens a centred dialog
- **WHEN** an owner or editor activates "Refine with AI" from the "Dashboard actions" menu at a window wider than 768 px
- **THEN** a modal dialog titled "Refine with AI" opens at the ask dialog's width, and no side drawer is present

#### Scenario: Phone opens the bottom sheet
- **WHEN** an owner or editor activates "Refine with AI" at a 390 px wide window
- **THEN** the dialog opens as the swipe-dismissable bottom sheet, like the panel ask sheet

#### Scenario: Pending, result and error states
- **WHEN** the user submits a refinement message
- **THEN** the submit button shows a spinner and the status region announces progress until the turn completes
- **AND WHEN** the turn succeeds
- **THEN** the turn appears in the thread below the form with "Review & apply", and the dialog stays open
- **AND WHEN** a later turn fails with a model error
- **THEN** a banner error appears below the thread, the message is still in the field, and its retry re-sends it

#### Scenario: Closing returns focus
- **WHEN** the user presses Escape in the dialog opened from the menu
- **THEN** the dialog closes and focus is on the "Dashboard actions" menu trigger
