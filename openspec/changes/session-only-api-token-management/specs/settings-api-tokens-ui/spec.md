## MODIFIED Requirements

### Requirement: Settings exposes a Personal access tokens section
The Settings page SHALL include a "Personal access tokens" section that fetches and lists the caller's own
tokens on mount, independently of the other Settings sections' loading/error state (matching the page's
existing per-section gating). Each listed token SHALL show its expiry date, or an indication that it never expires
when the server reports no expiry.

#### Scenario: Section lists existing tokens
- **WHEN** a user with existing PATs opens Settings
- **THEN** the Personal access tokens section shows each token's name, created date, last-used date
  (or an indication it has never been used), and expiry date

#### Scenario: A token with no expiry is labelled as such
- **WHEN** the token list contains a token whose `expiresAt` is `null`
- **THEN** that token's row says it never expires instead of showing a date

#### Scenario: An expired token is labelled as such
- **WHEN** the token list contains a token whose `expiresAt` is in the past
- **THEN** that token's row says it has expired

#### Scenario: Section shows an empty state with none created yet
- **WHEN** a user with no PATs opens Settings
- **THEN** the Personal access tokens section shows an empty state and a way to create one
