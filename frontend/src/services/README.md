# Services

Cross-feature HTTP/error-handling infrastructure: `httpClient.ts` (the
shared axios instance), `classifyRequestError.ts`,
`extractErrorMessage.ts`, `uploadImageUrl.ts` (the one builder/resolver of
upload image URLs against the API origin, HEL-2104), `apiUrl.ts` (the one
builder of a raw, non-axios `/api/...` URL against the API origin, HEL-2117;
a lint guard rejects a bare root-relative `/api` URL elsewhere).

**Belongs here:** infrastructure every feature's API client builds on.
**Does not belong here:** a feature's own API calls — those live in that
feature's own `services/` (e.g. `features/dashboards/services`,
`features/sources/services`) and import from here.
