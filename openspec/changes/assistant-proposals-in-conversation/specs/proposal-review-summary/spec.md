## ADDED Requirements

### Requirement: The details toggle shows a disclosure chevron

The "Show details" toggle SHALL show the same disclosure chevron other disclosures in the app use, pointing to show
its state, hidden from assistive technology.

#### Scenario: The chevron follows the state

- **WHEN** the person opens "Show details"
- **THEN** the chevron turns to its open orientation and `aria-expanded` is `true`

### Requirement: A failed name list says so

When the Outputs list fails to load for a dashboard proposal review (in the conversation card or its full-size
view), the review SHALL show a visible line saying the Outputs could not be loaded, and Apply SHALL stay available.

#### Scenario: The Outputs list fails to load

- **WHEN** a dashboard proposal is reviewed and the Outputs list request fails
- **THEN** the review shows that the Outputs could not be loaded, and Apply is still enabled

### Requirement: Nested settings read as text

A setting whose value is a non-empty object SHALL read as its entries ("Key: value, …"), recursively within the
existing length bound, and never as "an object"; past the bound it SHALL read as a count of settings.

#### Scenario: A patch-set create with a nested config

- **WHEN** a patch-set create edit's `config` holds an object of plain values
- **THEN** the review shows those values as labelled text, not "Config: an object"
