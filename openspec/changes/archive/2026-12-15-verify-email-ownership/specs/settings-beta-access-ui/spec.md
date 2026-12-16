## MODIFIED Requirements

### Requirement: Settings exposes a tier-aware Beta access section
The Settings page SHALL include a "Beta access" section. For a `free`-tier user whose email address is verified it SHALL offer a
"Request Beta access" action and an invite-code entry field with a redeem action. For a `free`-tier user whose address is
unverified it SHALL instead say that the address must be verified first, with the same send-link action as the verification
banner (or the statement that this server cannot send email). For a `beta` or `owner` user it SHALL instead confirm their
current access and SHALL NOT offer request/redeem controls. The section SHALL follow the existing Settings section patterns
(shared TextField, explicit action buttons, inline error/status presentation).

#### Scenario: Free user sees request and redeem controls
- **WHEN** a verified `free`-tier user opens Settings
- **THEN** the Beta access section shows a request action and a code-entry field with a redeem action

#### Scenario: Unverified free user is told to verify
- **WHEN** an unverified `free`-tier user opens Settings
- **THEN** the section says to verify the address first and shows no request or code-entry controls

#### Scenario: Beta user sees confirmation instead of controls
- **WHEN** a `beta`- or `owner`-tier user opens Settings
- **THEN** the Beta access section confirms their access and shows no request or code-entry controls
