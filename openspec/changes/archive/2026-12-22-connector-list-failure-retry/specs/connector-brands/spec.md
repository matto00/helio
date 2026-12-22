## ADDED Requirements

### Requirement: Connector picker tells a failed list from an empty one

The connector picker shown by every Add source form that offers one (today the REST API and Google Sheets forms)
SHALL, when the user's connector list failed to load, show that the connectors could not be loaded, with a Retry
action, and SHALL NOT say that no connector exists or offer to create one. Retry SHALL request the connector list
again; while that request is in flight Retry SHALL be disabled. If it succeeds the picker SHALL show the loaded list
(or the empty state, if the list is empty); if it fails again the failure and Retry SHALL stay. Retry SHALL NOT clear
or reset any other field of the form. The empty state ("No <brand> Connector yet" with its create offer) SHALL be
shown only when the list loaded and holds no connector of the selected brand. No form SHALL need to opt in to this.

#### Scenario: REST form with a failed connector list
- **WHEN** the user opens the REST API form and the connector list request fails
- **THEN** the picker says the connectors could not be loaded and offers Retry, and there is no "No REST Connector
  yet" text and no "+ Create new Connector" offer

#### Scenario: Retry keeps the form's contents
- **WHEN** the user has typed into the REST API form's fields, the connector list failed to load, and the user
  presses Retry and the list then loads
- **THEN** the list is requested again, the picker shows the user's REST connectors, and every field the user typed
  still holds what was typed

#### Scenario: Retry fails again
- **WHEN** the user presses Retry and the connector list request fails again
- **THEN** the failure and an enabled Retry are shown again, and no empty state appears

#### Scenario: Empty list after a successful load
- **WHEN** the connector list loads and holds no connector of the selected brand
- **THEN** the picker shows "No <brand> Connector yet" with the create offer, and no failure or Retry

#### Scenario: Every picker behaves the same
- **WHEN** the connector list fails to load in the Google Sheets form
- **THEN** it shows the same failure and Retry as the REST API form
