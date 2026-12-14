# ask-ui Specification

## Purpose
Ask a question of a dashboard or an Output from the web app, read a cited answer, and pin it as an insight Output.

## Requirements

### Requirement: Ask surfaces
The web app SHALL offer an ask surface for one dashboard panel, reached from the "Ask about this panel" item of the
panel's ⋮ menu (desktop grid) and from an "Ask about this panel" button in the panel detail modal's header (the phone
stack, which has no ⋮ menu, opens that modal on tap), and one for an Output with a saved server row, inside the Output
sheet. The panel entry SHALL appear only
on an Output panel bound to a live Output, for the dashboard's owner and its named editor and viewer grantees; markdown,
image, form and other non-Output panels, and a panel whose Output was removed, SHALL NOT offer it. The dashboard meta
row and the command bar SHALL NOT offer "Ask about this dashboard". Each surface SHALL hold a labelled question field
(1..2000 characters after trimming, with submission disabled outside that range) and a submit control. It SHALL post
`{question}` to `POST /api/dashboards/:id/panels/:panelId/ask` or `POST /api/outputs/:id/ask` respectively, and nothing
else. The ask surface SHALL NOT offer a model choice, and SHALL NOT appear on a public or share-token view, in
Output-sheet create mode, or for a pipeline-draft Output whose id is a client id.

#### Scenario: Ask from the dashboard
- **WHEN** a signed-in beta user opens "Ask about this panel" from an Output panel's ⋮ menu, types a question and submits
- **THEN** exactly one `POST /api/dashboards/:id/panels/:panelId/ask` with body `{question}` is sent, and a pending
  state is announced until it settles

#### Scenario: No dashboard-level entry
- **WHEN** a user opens a dashboard on desktop or at 390 px
- **THEN** no control or menu item labelled "Ask about this dashboard" is present

#### Scenario: Ask from a panel at phone width
- **WHEN** a signed-in beta user at 390 px taps an Output panel in the stack and activates "Ask about this panel" in the
  detail modal, then submits a question
- **THEN** the ask sheet opens above the detail modal and exactly one `POST /api/dashboards/:id/panels/:panelId/ask` is
  sent

#### Scenario: Non-Output panel
- **WHEN** a user opens the ⋮ menu, or the detail modal, of a markdown, image or form panel
- **THEN** it has no "Ask about this panel" entry

#### Scenario: Ask from the Output sheet
- **WHEN** the user opens the sheet of a saved Output and asks from its ask section
- **THEN** exactly one `POST /api/outputs/:id/ask` is sent

#### Scenario: No ask for an unsaved or draft Output
- **WHEN** the Output sheet is open in create mode, or for an Output that exists only in a pipeline draft
- **THEN** no ask section is rendered

### Requirement: Answer card with citation chips
A `200` answer SHALL render in an answer card through HEL-1744's `InsightMarkdown` (sanitized markdown). Each `[cN]`
marker for a citation in the response SHALL render as HEL-1744's `CitationChip`, which opens the cited Output's
provenance. A marker for an id the response does not cite SHALL render as plain text. Cited Outputs SHALL be listed by
name. The card SHALL never show a model, token count or cost.

#### Scenario: Cited answer
- **WHEN** the response carries an answer with markers `[c1]` and `[c2]` and both citations
- **THEN** the card shows two chips with ordinals 1 and 2, and activating one opens the provenance popover of its
  cited Output, anchored at the chip, with Escape returning focus to the chip

### Requirement: Pin as insight
The answer card SHALL show a "Pin as insight" action if and only if the response's `pin` is non-null. Activating it
SHALL POST `pin.request` unchanged to `/api/pipelines/:pin.pipelineId/outputs`, never adding answer text. On success
from the panel ask surface, when the signed-in user owns the dashboard, the new Output SHALL be placed on that
dashboard as a panel. A successful pin SHALL be announced, the action SHALL not be repeatable for the same answer, and
after a successful create the client SHALL start one render of the new Output with trigger `pin`
(`POST /api/outputs/:id/insight/refresh` with `{"trigger":"pin"}`); a failed render request SHALL NOT fail or revert the
pin, and the new insight Output SHALL show the not-yet-rendered state until its first attempt is recorded, then the
insight panel state for that attempt (for example the failed state when no model is configured). On the Output sheet, while a
pipeline draft exists, the pin action SHALL be disabled with a visible reason.

#### Scenario: Viewer sees no pin
- **WHEN** the response's `pin` is `null`, as for a dashboard viewer without a pipeline edit grant
- **THEN** no pin action is rendered

#### Scenario: Pin disabled during a draft
- **WHEN** the Output sheet's pipeline has an open draft and the answer carries a pin
- **THEN** the pin action is disabled and states that the draft must be saved or discarded first

#### Scenario: Editor pins
- **WHEN** a dashboard owner who can edit the cited pipeline pins an answer from a panel ask
- **THEN** one insight Output is created from the server-built body, a panel bound to it is placed on the dashboard, and
  the panel shows the not-yet-rendered state until the pin render's first attempt is recorded

#### Scenario: Pin starts one render
- **WHEN** a pin's create succeeds
- **THEN** exactly one refresh request with `{"trigger":"pin"}` is sent for the new Output, and a failing refresh
  request still leaves the pin announced as successful

### Requirement: Quota, limit and error states
A free-tier user SHALL see an upsell linking to beta access instead of the question field, and a `403 TIER_FORBIDDEN`
response SHALL show the same upsell. `429 CHAT_LIMIT_REACHED` SHALL show the daily-limit message. `422
ASK_ANSWER_TRUNCATED` SHALL ask for a narrower question. Any other `422` SHALL show that no grounded answer could be
produced, without echoing server reason text. Any other failure, including any `5xx`
and a network error, SHALL show a generic error with a retry that re-sends the same question. Each state SHALL be
announced to assistive technology, and the question SHALL be kept.

#### Scenario: Free tier
- **WHEN** a free-tier user opens Ask
- **THEN** the upsell is shown and no ask request is sent

#### Scenario: Ungrounded
- **WHEN** the ask returns `422`
- **THEN** the card shows the not-grounded message and the question stays in the field

### Requirement: Keyboard and focus
Every ask control SHALL be reachable and operable by keyboard. Opening the panel ask drawer SHALL move focus to the
question field, and closing it SHALL return focus to that panel's ⋮ menu trigger when opened from the menu, or to the
detail modal's "Ask about this panel" button (with the detail modal still open) when opened from there. When an answer or error arrives,
focus SHALL stay where it was, and the result SHALL be announced through a live region. Every control SHALL meet the
44 px touch-target floor on phone.

#### Scenario: Drawer focus return
- **WHEN** a keyboard user opens "Ask about this panel" from a panel's ⋮ menu and then closes the drawer with Escape
- **THEN** focus returns to that panel's ⋮ menu trigger

### Requirement: Ask on a shared dashboard

The panel ask surface SHALL be offered on a dashboard the caller holds a named `viewer` or `editor` grant on, from the
same panel entries as on an owned dashboard (the ⋮ menu item and the detail modal button). On a dashboard the caller does not own, the ask flow (opening the
surface, asking, reading the answer and opening a citation's provenance) SHALL NOT send any request to `/api/outputs/*`
or `/api/pipelines/*`, except the pin action's own requests when the server returned a non-null `pin` (the caller can
edit the cited pipeline). A citation chip there SHALL open provenance through
`GET /api/dashboards/:id/panels/:panelId/provenance` for a panel on that dashboard bound to the cited Output; when no
loaded panel of that dashboard binds the cited Output, the chip SHALL render as its plain ordinal with no provenance
action. Cited Outputs SHALL be listed by name only, never as a link. The pin action SHALL follow the response's `pin`
unchanged (none when `pin` is `null`). A free-tier grantee SHALL see the existing upsell in place of the question field,
and no ask request SHALL be sent.

#### Scenario: Viewer grantee asks a shared dashboard

- **WHEN** a beta-tier user holding only a viewer grant on a dashboard (no pipeline grant) opens "Ask about this panel"
  on one of its Output panels and submits a question
- **THEN** exactly one `POST /api/dashboards/:id/panels/:panelId/ask` is sent, the answer card renders, no pin action is
  rendered, and no request to `/api/outputs/*` or `/api/pipelines/*` is sent

#### Scenario: Grantee opens a citation's provenance

- **WHEN** that viewer activates a citation chip in the answer
- **THEN** the provenance popover loads from `/api/dashboards/:id/panels/:panelId/provenance` of a panel bound to the
  cited Output, and `/api/outputs/:id/provenance` is not requested

#### Scenario: Editor grantee without a pipeline grant

- **WHEN** a beta-tier user holding an editor grant on the dashboard and no grant on the cited pipeline asks a panel
- **THEN** the answer card renders with no pin action

#### Scenario: Free-tier grantee

- **WHEN** a free-tier user holding a viewer grant opens "Ask about this panel" on the shared dashboard
- **THEN** the upsell is shown in place of the question field and no ask request is sent

#### Scenario: Owner unchanged

- **WHEN** the dashboard's owner asks a panel and opens a citation chip
- **THEN** the chip's provenance loads from `/api/outputs/:id/provenance` as before, and the pin action is shown when
  `pin` is non-null

### Requirement: Question resets with the answer on a scope change
When an ask surface's scope changes (a different panel in the drawer, or a different Output on the sheet), the typed
question SHALL be cleared together with the answer, pending state and error. Within one scope the question SHALL still
be kept in every state.

#### Scenario: Dashboard switch with the drawer mounted
- **WHEN** a user types a question in the ask drawer for panel A, closes it, and opens "Ask about this panel" on panel B
- **THEN** the question field is empty and no answer or error from A is shown

#### Scenario: Same scope keeps the question
- **WHEN** an ask for the current panel returns an error
- **THEN** the question stays in the field

### Requirement: Panel ask title names the panel
The panel ask drawer (desktop) and sheet (at or below 768 px) SHALL be titled `Ask about "<panel title>"`, using the
panel's current title from the loaded panels, and the dialog's accessible name SHALL be that same full string. When the
panel's title is blank after trimming, or the panel is not among the loaded panels, the title SHALL be
"Ask about this panel". A title too long for the header SHALL be shortened visually only, to at most two lines ending
in an ellipsis, with the full text kept in the DOM, in the heading's tooltip and in the accessible name. The entry
points (the ⋮ menu item and the detail modal button) SHALL keep the label "Ask about this panel".

#### Scenario: Titled panel
- **WHEN** a user opens the ask for a panel titled "Revenue by month"
- **THEN** the drawer's heading reads `Ask about "Revenue by month"` and the dialog's accessible name is the same

#### Scenario: Long title
- **WHEN** a user opens the ask for a panel with a 160-character title, at desktop width or at 390 px
- **THEN** the heading occupies at most two lines, the dialog is no wider than without it, and the full title is in
  the DOM and the accessible name

#### Scenario: Untitled or unknown panel
- **WHEN** the panel's title is blank or the panel is not among the loaded panels
- **THEN** the heading and accessible name are "Ask about this panel"

#### Scenario: Renamed while open
- **WHEN** the panel is renamed while its ask drawer is open
- **THEN** the heading shows the new title
