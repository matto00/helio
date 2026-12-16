## ADDED Requirements

### Requirement: Registration starts email verification
A successful `POST /api/auth/register` SHALL create the account unverified, issue a verification link per the `email-verification`
capability, and return the user with `emailVerification`. Issuing or sending the link SHALL NOT delay the response on the email
provider and SHALL NOT fail the registration. A refused registration SHALL send no email.

#### Scenario: Registration with a slow provider
- **WHEN** the email provider has not answered yet
- **THEN** the `201` response has already been returned

#### Scenario: Duplicate address
- **WHEN** registration is refused with `409`
- **THEN** no email is sent to the existing account
