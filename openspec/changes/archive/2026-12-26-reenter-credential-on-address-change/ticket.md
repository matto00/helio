# HEL-2274: Ask for the credential again when a Connector moves to another address

## Description
Editing only the base URL of a Connector keeps its stored credential. A credential belongs to the address it was entered for, so moving a Connector to another address must ask for the credential again.

## Acceptance criteria
- Moving a Connector to another origin (scheme, host or port) needs the credential to be entered again in the same request, or removes it. A path-only change on the same origin keeps it.
- The rule holds in the API, with a clear message, and the edit form asks for the credential when it applies.
- Decide whether a personal access token may change the origin of a Connector that has a credential at all.
- Look for the same pattern elsewhere and fix it or say why nothing is needed: a SQL source whose host or port is edited while its password is kept, an S3 source's custom endpoint, a source URL or path that can override the Connector's host, redirects, and default headers.
- Tests are red first, and check that the stored credential is only sent to the address it was entered for.
- Existing Connectors keep working. No migration.
