# HEL-1924: A malformed JSON body's 400 echoes the request input on signed-in routes

## Description

HEL-1010 found that a truncated JSON body on the connector completion submit route echoed the token back in the `400`, and fixed it for the completion routes only with a scoped rejection handler. On other signed-in routes, `topLevelRejectionHandler` still returns spray-json's parse message, which quotes the request input. A body carrying a secret (a password, an API key in a connector config) would be echoed back in the response. HEL-1861 covers logs, not response bodies.

Origin: follow-up of HEL-1010 (owner filed as standalone, 2026-12-01). HEL-1010's scoped handler and red run: `openspec/changes/archive/2026-12-01-completion-token-off-query-string/`.

## Acceptance criteria

- A malformed or truncated JSON body on any route answers a fixed `400` message that quotes none of the input.
- A test sends a truncated body containing a marker value to a representative set of routes and asserts the marker is absent from every response.
- Useful client-facing detail (e.g. which field is malformed) is kept only where it does not include input text.

## Driver brief (binding additions)

- The test covers signed-in, public/optional-auth, PAT-authenticated, and multipart-adjacent JSON routes; it enumerates how routes unmarshal bodies and covers each mechanism, not just `entity(as[...])`; it asserts the marker is absent from every response body AND header.
- Red first: that test run on main, committed as `.txt`, then mutations (restore the raw message in each changed handler) that turn it red.
- Planning enumerates every path a body-parse failure can surface (rejection handlers, exception handlers, any route catching `DeserializationException`/`JsonParser.ParsingException` itself, `RequestValidation`) and says whether HEL-1010's scoped handler can be folded into the global one.
- Check what the web client and helio-mcp read from these 400 bodies; a client that displays the parser message must still show something sensible. Record it.
- Do not change any non-400 response. No migration expected.
