## MODIFIED Requirements

### Requirement: The meta row carries the dashboard's actions with one primary
The meta row SHALL show the save-state indicator after its facts, and SHALL end with the actions Edit layout, Share and Add panel, in that order, followed by the dashboard appearance editor and a "Dashboard actions" menu containing "Refine with AI". The meta row SHALL NOT carry an assistant (conversation) trigger at any width, in the row or in its "Dashboard actions" menu; conversations are reached from the rail. Add panel SHALL be the only primary (accent) control in the row. Share SHALL open the same share dialog, under the same availability rule, as the context list's Share action. Add panel SHALL open the same panel creation flow, with the same disabled state, as the existing Add panel action. Edit layout and the edit tools SHALL be offered only while the movable desktop grid is what the dashboard renders (below the `sm` boundary the read-only stack renders and panels cannot be moved). The appearance editor SHALL stay in the row at every width. As the row narrows, controls MAY become icon-only or move into the "Dashboard actions" menu, keeping their accessible names and handlers; actions SHALL NOT wrap onto a second line, and Add panel SHALL keep its visible label.

#### Scenario: Add panel from the meta row
- **WHEN** the user activates Add panel in the meta row
- **THEN** the panel creation flow opens for the selected dashboard

#### Scenario: Share from the meta row
- **WHEN** the user activates Share
- **THEN** the dashboard's share dialog opens

#### Scenario: Former command-bar controls
- **WHEN** the meta row is shown
- **THEN** the save-state indicator, the appearance editor and "Refine with AI" are reachable from it

#### Scenario: No conversation trigger at any width
- **WHEN** the meta row is shown at any width tier, with or without a selected dashboard, in view or edit mode
- **THEN** neither the row nor its "Dashboard actions" menu contains an "Open assistant" control

#### Scenario: Narrow content column in view mode
- **WHEN** edit mode is off, the movable desktop grid renders, and the row's content width (inside its inline padding) is about 784px (1280px window, context list at 400px)
- **THEN** Edit layout, Share and the appearance editor are icon-only with their accessible names, every action is on one line, and Add panel keeps its label

#### Scenario: Narrow content column in edit mode
- **WHEN** edit mode is on at the same 1280px window with the context list at 400px (content width about 784px)
- **THEN** Undo, Redo, Tidy layout and Done are icon-only, Share is reachable through the "Dashboard actions" menu, every action is on one line, and Add panel keeps its label

#### Scenario: Overflow menu tier
- **WHEN** the row's content width (inside its inline padding) is narrower than 640px with edit mode off, or narrower than 790px with edit mode on
- **THEN** Share is reachable through the "Dashboard actions" menu and the actions stay on one line

#### Scenario: Read-only stack
- **WHEN** the content column is narrower than the `sm` boundary (820px window, context list at 400px) so the read-only stack renders
- **THEN** Edit layout is not offered, Add panel, Share and the other actions remain reachable on one line

#### Scenario: No dashboard selected at any width
- **WHEN** no dashboard is selected and the row is narrow
- **THEN** the row renders without an assistant button and without dashboard actions

#### Scenario: Accent discipline
- **WHEN** the meta row renders with any accent preset in either theme
- **THEN** Add panel is the only accent-coloured control in the row
