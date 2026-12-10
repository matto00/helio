## MODIFIED Requirements

### Requirement: A command-bar quick-launcher opens the active conversation as an overlay on any route
The app command bar SHALL include a persistent icon-button trigger, visible on every authenticated route except
`/chat` and the dashboard view (on either shell: neither the desktop dashboard meta row nor the phone dashboard
view's command bar carries it), that opens the active conversation as a `Modal` overlay without navigating away from
the current page. The overlay SHALL be reachable by both a mouse click and a keyboard shortcut; on the dashboard view
the keyboard shortcut and the command palette's "Open assistant" action remain the ways to open it.

#### Scenario: The quick-launcher trigger is visible on a non-chat route
- **WHEN** the user is on any authenticated route other than `/chat` and the dashboard view (e.g. `/pipelines`)
- **THEN** the command bar shows a quick-launcher trigger button

#### Scenario: Activating the trigger opens the overlay without navigation
- **WHEN** the user clicks the quick-launcher trigger while on `/pipelines`
- **THEN** the chat overlay opens and the URL remains `/pipelines`

#### Scenario: The keyboard shortcut opens the overlay
- **WHEN** the user presses the quick-launcher's keyboard shortcut
- **THEN** the chat overlay opens, matching the click-triggered behavior

#### Scenario: The trigger on the rail-shell dashboard view
- **WHEN** the user is on the dashboard view at 1280px wide or at 390px wide
- **THEN** no quick-launcher trigger button is shown in the dashboard's toolbar, and the quick-launcher keyboard
  shortcut still opens the overlay
