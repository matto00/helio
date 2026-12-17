## MODIFIED Requirements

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
