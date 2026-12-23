# feature-flags Specification

## Purpose
Per-tier feature flags: one backend config object turns any feature on or off for the account tiers free, beta and
owner, the backend resolves each flag for a user, and the frontend only checks the resolved on/off answer.

## Requirements

### Requirement: One config object of flags
The backend SHALL declare every feature flag in one config object. Each flag SHALL have a unique name, a one-line
description, and the set of account tiers (free, beta, owner) it is on for. Turning a flag on or off for a tier SHALL
be a one-line change to that object with no other file to edit.

#### Scenario: Flag on for one tier only
- **WHEN** a flag's tier set is exactly `{owner}`
- **THEN** the flag resolves on for an owner-tier user and off for a free-tier and a beta-tier user

#### Scenario: Flag off for every tier
- **WHEN** a flag's tier set is empty
- **THEN** the flag resolves off for free, beta and owner users

### Requirement: Flag with missing setup is off
A flag MAY declare the server settings it needs. When a flag is on for at least one tier but its settings are missing,
the backend SHALL resolve it off for every tier and SHALL log exactly one warning at startup naming the flag and the
missing settings (never their values).

#### Scenario: On but not set up
- **WHEN** the Google Sheets flag is on for owner and the Sheets redirect URI is unset
- **THEN** the flag resolves off for owner and the startup log carries one warning naming `googleSheets`

#### Scenario: Sheets on without the app address
- **WHEN** the Google Sheets flag is on for owner, its own settings are present and `HELIO_APP_URL` is unset
- **THEN** the flag resolves on for owner, the startup log carries one warning naming `googleSheets` and
  `HELIO_APP_URL`, and starting the grant answers `503 GOOGLE_SHEETS_UNAVAILABLE`

### Requirement: Environment override
The backend SHALL read an optional `HELIO_FEATURE_FLAGS` environment variable at startup that replaces the tier set of
the named flags (`name=tier,tier;name=none`). Flags it does not name SHALL keep the config object's value. An unknown
flag name or tier SHALL be ignored with a startup warning and SHALL NOT stop the backend from starting. Every applied
override SHALL be logged once at startup. The override is subject to the same missing-setup rule.

#### Scenario: Turned off in production without a release
- **WHEN** the config object has a flag on for owner and `HELIO_FEATURE_FLAGS` sets that flag to `none`
- **THEN** the flag resolves off for every tier

#### Scenario: Malformed override
- **WHEN** `HELIO_FEATURE_FLAGS` names an unknown flag
- **THEN** the backend starts, logs a warning, and every flag keeps its config-object value

### Requirement: Signed-in user carries resolved flags
Every response that returns the signed-in user (`GET /api/auth/me`, login, register, Google sign-in, MFA verify, beta
redeem) SHALL carry `features`: an object with one boolean per declared flag, resolved for that user's tier. It SHALL
carry no tiers, rules or descriptions.

#### Scenario: /me for a free user with Sheets off
- **WHEN** a free-tier user calls `GET /api/auth/me` and the Sheets flag is off for free
- **THEN** the body's `features.googleSheets` is `false`

#### Scenario: /me after an upgrade
- **WHEN** a user's tier changes to one the flag is on for
- **THEN** the next `GET /api/auth/me` answers that flag `true`

### Requirement: Frontend only checks the flag
The frontend SHALL decide whether to render a flagged component only from the signed-in user's `features` value, and
SHALL treat a missing user, a missing `features` object or a missing flag as off. It SHALL hold no tier lists, rules or
default-on values for any flag.

#### Scenario: Missing flag
- **WHEN** the signed-in user's `features` has no `googleSheets` key
- **THEN** the Google Sheets components are not rendered

#### Scenario: Server and client agree on the wire
- **WHEN** the backend's real `/me` body for Sheets on, off, and on for one tier only is fed to the frontend's check
- **THEN** the check answers on, off, and on only for the user of that tier
