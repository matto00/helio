# HEL-1717: Connectors: custom request headers under an "Advanced" dropdown

## Description

A connector can only send one credential header today. There's no way to add other request headers, so some APIs can't
be connected at all.

**Found while** adding Linear as a connector (Nov 10). Linear's GraphQL endpoint rejects the request with HTTP 400 (CSRF
block) unless it carries `Content-Type: application/json` or `apollo-require-preflight: true`. The Add connector form has
no place for either.

**Ask**

- Add an "Advanced" dropdown to the Add/Edit connector form, collapsed by default.
- Inside it, a list of extra request headers (name + value) sent on every request to that host.
- Header values are not secret by default; the credential stays in its own field.

This is a product gap, not an MCP issue.

## Acceptance Criteria

- A Linear connector at `https://api.linear.app` with `Content-Type: application/json` set under Advanced can POST to
  `/graphql` and return data. (Proved in this change against a local stub HTTP server that behaves like Linear's CSRF
  block; the real-Linear check is left to the owner. No real third-party credential is used.)
- Existing connectors with no extra headers behave the same.

## Driver brief additions (binding)

- Header names and values are validated (no CR/LF injection, no empty names, length and count limits). A custom header
  never silently replaces the credential header or a header the driver sets itself.
- Header values are not secret, but are not logged in a way that leaks a token pasted there anyway.
- Advanced is collapsed by default; DESIGN.md shared disclosure and form components; both themes, keyboard, screen
  reader, phone width.
- Update the helio-api-contract skill for any route or shape change; helio-mcp tool descriptions only if the agent
  surface changes. No helio-mcp deploy.
- Migrations: none expected (defaultHeaders lives in the stored config JSON). V166 reserved if needed. A stored-shape
  change needs a read-back test of existing rows.
