## ADDED Requirements

### Requirement: The edit form serves a sign-in that is still to be set up
The edit form of a Connector of this type SHALL show the redirect address with a way to copy it, also while the Connector is
pending. On a server that is not configured for signing in it SHALL say so instead. A name changed in that form but not saved SHALL
survive a sign-in started from it: when the browser returns with any outcome, the form SHALL be open again with that name, still
unsaved, unless the user was signed out of Helio meanwhile. The name SHALL NOT be saved by signing in, SHALL be kept for that user only and for at most 15 minutes, and nothing else
typed in the form SHALL be kept.

#### Scenario: The owner of an agent-prepared Connector
- **WHEN** the owner opens the edit form of a Connector an agent prepared, before or after its completion
- **THEN** the redirect address is shown and can be copied

#### Scenario: A name not saved yet
- **WHEN** the user changes the name, picks "Sign in" and comes back from the provider
- **THEN** the edit form is open with the changed name, and the stored name is unchanged until the user saves

#### Scenario: No unsaved name
- **WHEN** the user signs in without having changed the name
- **THEN** the return shows the outcome on the Connectors page and opens no form
