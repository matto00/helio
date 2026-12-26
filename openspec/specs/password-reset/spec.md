# password-reset Specification

## Purpose
Self-service recovery of a password account by an emailed single-use link: what is sent to whom, what a reset changes
and ends, and how a request hides whether an account exists.

## Requirements

### Requirement: Requesting a reset does not reveal whether an account exists

`POST /api/auth/password-reset/request` with `{"email"}` SHALL be public and SHALL answer `202 {"status":"requested"}`
for every well-formed address, without waiting for any lookup, count, write or send that depends on the account. Status,
body and headers SHALL be the same for a password account, an unverified account, a Google-only account, an account over
its limit and an unknown address. A malformed address SHALL get `400`. Application logs SHALL NOT contain the address,
the account or which case applied.

#### Scenario: Known and unknown addresses

- **WHEN** a reset is requested for a verified password account, an unverified one, a Google-only one, one over its
  limit and an unknown address
- **THEN** all five answers have the same status, body and headers

#### Scenario: The answer does not wait for the mail or the database

- **WHEN** the email provider never answers, or every read and write of the accounts table is blocked
- **THEN** the request is still answered `202`

#### Scenario: A request changes nothing

- **WHEN** a reset is requested and its link is not used
- **THEN** the current password still signs in and every session stays valid

### Requirement: What each account receives

A verified account with a password SHALL receive one reset link, also when it can sign in with Google. An unverified
password account SHALL receive its verification link and no reset link, worded to say that the address must be confirmed
before the password can be reset. An account with Google sign-in and no password SHALL receive an email telling it to
sign in with Google, with no token. An unknown address SHALL receive nothing. Every email SHALL hold only fixed text and
links built from `HELIO_APP_URL`.

#### Scenario: Password account

- **WHEN** a reset is requested for a verified password account
- **THEN** exactly one email is sent there, containing `<HELIO_APP_URL>/reset-password#token=<token>`, and only the
  token's hash is stored

#### Scenario: Unverified password account recovers

- **WHEN** a signed-out user of an unverified password account requests a reset, confirms the verification link they
  receive and requests a reset again
- **THEN** the second request sends a reset link that sets a new password

#### Scenario: Google-only account

- **WHEN** a reset is requested for a Google-only account
- **THEN** one email tells the user to sign in with Google, and no link in it can set a password

#### Scenario: Unknown address

- **WHEN** a reset is requested for an address with no account
- **THEN** no email is sent

### Requirement: Reset requests are limited per account and per client address

A reset link SHALL be sent at most once per 60 seconds and 3 times per rolling hour to one account, counted in the
database across instances and restarts. An account at its limit SHALL still hold a live link sent within the last hour.
A send the provider refused SHALL NOT count. A request over the account limit SHALL be answered like any other and send
nothing. One client address SHALL be limited to 10 requests per hour by default (`AUTH_PASSWORD_RESET_IP_LIMIT`),
answered `429` with `Retry-After` before the body is read.

#### Scenario: A stranger cannot block recovery

- **WHEN** a stranger has used up an account's hourly limit
- **THEN** the newest link in the owner's mailbox still resets the password

#### Scenario: Over the account limit

- **WHEN** a second request for an account arrives within 60 seconds
- **THEN** the answer is `202` and no email is sent

#### Scenario: Over the address limit

- **WHEN** one client address sends an 11th request within an hour, for any address
- **THEN** the answer is `429` with `Retry-After`

### Requirement: Using a reset link

`POST /api/auth/password-reset/confirm` with `{"token","password"}` SHALL set the password of the account the token was
issued to, once, within 1 hour, and SHALL need no session. It SHALL answer `200 {"status":"reset"}` and SHALL NOT sign
the user in. A password that breaks the sign-up rules SHALL get `400` and leave the link usable. Other refusals SHALL be
`400 {message, code}`: `RESET_LINK_EXPIRED` (past 1 hour or replaced by a newer link), `RESET_LINK_USED`,
`RESET_LINK_INVALID`. A token of another purpose SHALL be `RESET_LINK_INVALID` and stay unspent, and a reset token SHALL
never verify an address. No `GET` SHALL spend a link. No token and no password SHALL appear in logs, audit rows or
responses.

#### Scenario: New password works, old one does not

- **WHEN** a live link is used with a new password
- **THEN** signing in with the new password succeeds and with the old password fails

#### Scenario: Used, expired, replaced and tampered links

- **WHEN** such a link is submitted
- **THEN** it is refused with its code and the password is unchanged

#### Scenario: Two uses at once

- **WHEN** one live link is submitted twice at the same time with different passwords
- **THEN** exactly one answer is `200` and that password is the one that works

#### Scenario: Purposes do not mix

- **WHEN** a live verification token is submitted to the reset endpoint, and a live reset token to the verification
  endpoint
- **THEN** both are refused as invalid, nothing changes, and each still works for its own purpose

### Requirement: A reset ends every session and pending sign-in

In one transaction a reset SHALL set the password, spend the link and every other live reset link of the account, and
delete all its sessions and pending MFA challenges. If any part fails nothing SHALL change. A password sign-in or MFA
verification that started from the old password SHALL NOT establish a session after the reset commits. Google sign-in
SHALL keep working.

#### Scenario: Two sessions

- **WHEN** an account with two sessions is reset
- **THEN** both sessions get `401` on their next request

#### Scenario: Old-password sign-in in flight

- **WHEN** a sign-in has checked the old password but not yet created its session, and the reset commits first
- **THEN** the sign-in fails and no session exists

#### Scenario: Failure in the middle

- **WHEN** a statement of the reset fails
- **THEN** the old password, the sessions and the link are all unchanged

### Requirement: A reset revokes access tokens and MCP connections

In the same transaction a reset SHALL revoke every Personal Access Token of the account, scoped ones included, and every
MCP connection. Each SHALL be refused by the backend from the next request on. An MCP authorization code, access token or
refresh token issued before the reset SHALL NOT give access to the account after it. A token creation that was
authenticated before the reset SHALL NOT leave a working token after it. If revoking fails, the whole reset SHALL fail and
change nothing. A refused, expired or repeated reset SHALL revoke nothing. Other users' credentials SHALL be untouched.
Share links, access granted to other accounts, and unused connector completion links SHALL keep working. The audit row of the reset SHALL hold the numbers revoked and no token value, hash or
name.

#### Scenario: Token before and after

- **WHEN** an access token that just worked is used after its account's reset
- **THEN** the answer is `401`, and another user's token still works

#### Scenario: MCP connection

- **WHEN** a connected MCP client refreshes or calls a tool after the reset
- **THEN** it is refused and has to be authorized again

#### Scenario: Unused authorization code

- **WHEN** a code issued before the reset is exchanged after it
- **THEN** no call made with the result reaches the account

#### Scenario: Token creation in flight

- **WHEN** `POST /api/tokens` has authenticated but not yet inserted, and the reset commits first
- **THEN** the answer is `401` and the account has no token

#### Scenario: Refused or repeated link

- **WHEN** an expired, used, replaced or invalid link, or a password that breaks the rules, is submitted
- **THEN** every access token and MCP connection still works

#### Scenario: Revoking fails

- **WHEN** deleting the tokens fails
- **THEN** the old password, the sessions, the link and the tokens are all unchanged

#### Scenario: Share link

- **WHEN** a dashboard's owner resets the password
- **THEN** the dashboard's share link still opens it

### Requirement: A reset does not weaken MFA

A reset SHALL NOT change the TOTP secret, its enabled state, its last used step or the backup codes, and SHALL NOT
establish a session.

#### Scenario: MFA user after a reset

- **WHEN** a user with MFA signs in with the new password
- **THEN** the answer is an MFA challenge, and a session needs a TOTP or backup code that was not used before

### Requirement: Notice after a reset

After the reset commits the system SHALL send one email saying the password was changed, that access tokens and
connected apps were disconnected and have to be set up again, that share links still work, and what to do if it was not
the user. A failed or slow send SHALL NOT change the answer.

#### Scenario: The notice fails

- **WHEN** the provider refuses or never answers the notice
- **THEN** the answer is still `200` and the new password works

### Requirement: Honest availability

`GET /api/auth/password-reset/availability` SHALL answer `{"available": boolean}` from configuration only. When email is
not configured the request endpoint SHALL answer `503` with code `EMAIL_UNAVAILABLE` for every address, the sign-in page
SHALL say that password reset is unavailable in place of the link, and `/forgot-password` SHALL say so in place of the
form.

#### Scenario: Email not configured

- **WHEN** the server has no email settings
- **THEN** neither page offers to send a link, and both say reset is unavailable on this server

### Requirement: Reset pages

The sign-in page SHALL link to `/forgot-password`. Its confirmation SHALL NOT claim that an account exists or that an
email was delivered. `/reset-password` SHALL work signed in or out, SHALL remove the token from the address bar on load,
SHALL send nothing until the user submits a password, SHALL say before the submit and again after success that access
tokens and connected apps stop working, and SHALL be served with `Referrer-Policy: no-referrer` as the
rendered page's effective policy, installed PWA included. Expired, used, invalid and missing links SHALL each say what
is wrong and offer a new link.

#### Scenario: Opening the link changes nothing

- **WHEN** the link is opened and nothing is submitted
- **THEN** no confirm request is sent and the link still works

#### Scenario: Refused link

- **WHEN** an expired link is submitted
- **THEN** the page says it expired and links to `/forgot-password`

#### Scenario: Reset in a signed-in browser

- **WHEN** the reset succeeds in a browser that was signed in to that account
- **THEN** the app shows the sign-in page, not a signed-in view

### Requirement: A reset revokes webhook ingest tokens
In the same transaction a reset SHALL revoke the ingest token and delete the signing secret of every webhook source the
account owns, as it revokes access tokens. A token or signing-secret creation authenticated before the reset SHALL NOT
leave a working credential after it. Stored rows SHALL be kept. The audit row SHALL hold the number revoked, and the notice
email SHALL say that webhook tokens and signing secrets have to be created or entered again. If revoking fails, the whole
reset SHALL fail.

#### Scenario: Ingest token before and after
- **WHEN** an ingest token that just worked is used after its owner's reset
- **THEN** the answer is `401`, the source keeps its rows, and another user's ingest token still works

#### Scenario: Signing secret before and after
- **WHEN** a delivery signed with a secret that just worked arrives after the owner's reset
- **THEN** the answer is `401`, no encrypted copy of the secret remains, the source keeps its rows, and another user's
  signed source still works
