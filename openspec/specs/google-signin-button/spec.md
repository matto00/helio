# google-signin-button Specification

## Purpose
The look, assets and behaviour of the shared Google sign-in button on the login and register pages, which follows Google's branding guidelines and is served entirely by Helio.

## Requirements

### Requirement: Google sign-in button follows Google's branding guidelines
The login and register pages SHALL render their Google sign-in button from one shared component. The button SHALL show Google's official multicolour logo, unmodified and 20x20 px, with the text "Continue with Google" in Google Sans Medium 14/20. In the light theme it SHALL use Google's Light style (fill `#FFFFFF`, 1px stroke `#747775`, text `#1F1F1F`) and in the dark theme Google's Dark style (fill `#131314`, 1px stroke `#8E918F`, text `#E3E3E3`). These values take precedence over Helio's design tokens for this button only, and SHALL NOT change on hover, focus or press.

#### Scenario: Light theme
- **WHEN** `/login` or `/register` is shown in the light theme at 390 or 1280 px wide
- **THEN** the button uses the Light style values and shows the official logo

#### Scenario: Dark theme
- **WHEN** `/login` or `/register` is shown in the dark theme at 390 or 1280 px wide
- **THEN** the button uses the Dark style values and shows the official logo

#### Scenario: Prominence
- **WHEN** the button is shown beside the email and password form
- **THEN** it is as wide as the form's submit button and at least as tall

#### Scenario: Long text or zoom
- **WHEN** the page is zoomed to 200% or the text does not fit on one line
- **THEN** the text wraps inside the button, nothing is clipped, and the logo keeps its proportions

### Requirement: Google sign-in button assets are served by Helio
The button's logo and font SHALL be served from Helio's own origin. The button SHALL NOT load any script, font or image from Google, and its font SHALL NOT be a `data:` URL.

#### Scenario: Strict content security policy
- **WHEN** the page is served with a policy that allows fonts and images from `'self'` only
- **THEN** the button shows the logo and its font, and no violation is reported for either

### Requirement: Google sign-in button behaviour is unchanged

The shared component SHALL keep the sign-in start request, the legacy fallback when it fails, the return path, the
pending (disabled) state, the accessible name "Continue with Google" and the app's keyboard focus ring. The logo SHALL
be hidden from assistive technology.

#### Scenario: Click starts sign-in once

- **WHEN** the user activates the button twice in quick succession
- **THEN** one start request is sent and the button is disabled until the page navigates away or the start call is
  refused with `429`

#### Scenario: Keyboard focus

- **WHEN** the button receives keyboard focus
- **THEN** the app's focus ring is visible around it
