# HEL-2275: REST OAuth2: let a user sign in to a provider (authorization code)

## Description

Second half of HEL-595, split off on 2026-12-25. HEL-595 delivers OAuth2 client credentials, where Helio signs in as itself. This ticket adds the authorization-code flow, where a user signs in to a provider and grants access.

It waits for HEL-2257 (Twitch), which adds the parts this should share: the sign-in state store, one token refresh at a time across backend instances, and the sign-in panel. (Both are merged.)

## Scope

* A Connector auth type with authorization URL, token URL, client id, client secret and scope. The user registers our redirect address with their provider, so the form shows it to copy.
* Start, callback, status and disconnect, with state and PKCE.
* Tokens are encrypted, refreshed before they expire, and never shown. Refresh tokens may be single use.
* A Connector shows whether it is signed in or needs signing in again.
* A migration for the per-Connector state and grant.

## Acceptance criteria

* A user completes the consent, and a REST source reads data with their token. The token refreshes without them noticing.
* A revoked grant gives a clear "sign in again" message, in pipeline runs too.
* The client secret and all tokens never appear in a response, a log or an error. Changing an address they are sent to needs them to be entered again.
* Both URLs are user input: https only, and calls to the token URL go through the guarded client.
* Tests run against local fakes only.
