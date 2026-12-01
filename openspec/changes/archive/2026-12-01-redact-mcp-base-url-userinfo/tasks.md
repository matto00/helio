## Standing Constraints

- [C1] Every masking layer is proven by its own mutation going red, and leak tests use the normalization-sensitive fixture (raw and serialized userinfo both asserted absent).

## 1. Red first

- [x] 1.1 Add the HelioApiError constructor, httpClient network-failure, 429 and err.url tests, both fixtures (D7); run on unmodified code; commit the red output as .txt
- [x] 1.2 Add the tool-result and startup-line child-process tests (D7); run; commit the red output as .txt

### helio-mcp

- [x] 2.1 Add `maskUrlUserinfo` and `scrubUrlUserinfo` to `helio-mcp/src/requestUrl.ts` per D3; verify with the GUARD unit tests in 3.1
- [x] 2.2 Mask in `HelioApiError` constructor (url + message scrub, D4); verify the err.url tests go green
- [x] 2.3 Mask the configured base in the network-failure message and mask the 429 warn line (D5); verify 1.1 tests green
- [x] 2.4 Mask the stdio startup line in `index.ts` (D6); verify the 1.2 child-process test green

### Tests

- [x] 3.1 Add GUARD unit tests for `maskUrlUserinfo` and `scrubUrlUserinfo` (D7 list) in `requestUrl.test.ts`; verify green
- [x] 3.2 Relabel "RED-FIRST buildRequestUrl gives one URL..." to GUARD; correct the 100,000-slash comment after measuring it against the regex form (D8)
- [x] 3.3 Run each D7 mutation (a)-(g) on its own; record which test goes red; restore; commit the record as .txt
- [x] 3.4 Run the full helio-mcp jest suite from the repo root and `npm --prefix helio-mcp run typecheck`; both green
- [x] 3.5 Zero hits for `credential` (case-insensitive) in the diff's added lines (no split-word or allow-list workaround); also run backend CredentialSurfaceEnumerationSpec once
