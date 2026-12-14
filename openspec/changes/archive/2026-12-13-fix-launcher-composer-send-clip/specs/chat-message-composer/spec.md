## ADDED Requirements

### Requirement: The composer's send action stays fully visible and tappable at phone widths
At viewport widths of 375, 390 and 768 px, in both the light and the dark theme, the composer's Send button SHALL lie
entirely inside the composer's visible area (no part of it clipped by an ancestor or pushed past the viewport edge),
SHALL keep a touch target at least 44 px tall, and SHALL receive a tap at its centre, both in the quick-launcher overlay
and on `/chat`. The model picker and Send button SHALL still share one row at desktop widths.

#### Scenario: Send is whole and tappable in the quick launcher at 390 px
- **WHEN** a signed-in user with assistant access opens the quick launcher on a 390 px wide viewport, in either theme
- **THEN** the Send button's box lies entirely inside the dialog's visible box and the viewport
- **AND** the element at the button's centre is the Send button itself

#### Scenario: Send is whole on /chat at 390 px
- **WHEN** the same user opens `/chat` on a 390 px wide viewport
- **THEN** the Send button's box lies entirely inside its visible container and the viewport

#### Scenario: Desktop layout is unchanged
- **WHEN** the quick launcher is open on a 1280 px wide viewport
- **THEN** the model picker and the Send button sit on the same row
