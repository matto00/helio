## MODIFIED Requirements

### Requirement: Global bindings may opt into suppression while a modal surface is open
The declaration module SHALL provide a single shared guard reporting whether ANY modal surface is currently
open, including surfaces that are not native dialogs. Each global binding SHALL declare whether that guard
applies to it, so that a binding which opens a surface can be suppressed while another surface is open
without changing the behavior of bindings that do not opt in. Dismissing the open surface with `Esc` SHALL
remain unaffected.

#### Scenario: The guard detects a portalled modal surface, not only native dialogs
- **WHEN** a modal surface that is not a native dialog — such as the mobile navigation sheet —
  is open
- **THEN** the shared guard reports that a modal surface is open, exactly as it does for a native dialog

#### Scenario: A binding that opts in does not fire while a modal surface is open
- **WHEN** any modal surface is open and the user presses the help-overlay binding
- **THEN** nothing opens and the existing surface remains as it was

#### Scenario: A binding that does not opt in is unaffected
- **WHEN** the command palette is open and the user presses the command-palette binding
- **THEN** the binding still fires, because the palette is itself rendered as a modal surface and that
  binding does not opt into the guard

#### Scenario: Esc still dismisses the open modal
- **WHEN** a modal is open and the user presses `Esc`
- **THEN** that modal closes as it normally would

#### Scenario: The binding fires again once the modal closes
- **WHEN** the modal has been closed and the user presses the help-overlay binding
- **THEN** the help overlay opens
