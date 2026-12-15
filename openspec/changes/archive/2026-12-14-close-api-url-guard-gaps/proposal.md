## Why

HEL-2117's lint guard against root-relative `/api` URLs in `frontend/src` has three holes (HEL-2132): a direct read of `import.meta.env.VITE_API_BASE_URL` bypasses the trailing-slash strip in `config/apiOrigin.ts`; the `httpClient` exemption accepts a `/api` string in any argument of any `httpClient` member call; and a template that starts with an interpolation (`` `${x}/api/...` ``) is never inspected. None is a live bug today, but each lets a future change slip past the gate.

## What Changes

- Add a lint rule that reports any read of `VITE_API_BASE_URL` (member access, computed access, destructuring) in `frontend/src` production code except `frontend/src/config/env.ts`.
- Narrow the `httpClient` exemption in the existing `no-restricted-syntax` selectors to the URL argument of the request methods: the FIRST argument of `httpClient.get|post|put|patch|delete(...)`, and the `url` property of the first (config) argument of `httpClient.request(...)` (axios's `request` takes a config object). Any other argument position or any other member call is reported. For `request` this is a deliberate new allowance: today's guard reports `httpClient.request({ url: "/api/x" })`.
- Report a template literal in which a NON-first literal part starts with `/api` (`` `${x}/api/...` ``), with the same exemptions as the existing first-part selector.
- Extend `scripts/check-api-url-guard.mjs` with must-report and must-not-report cases for each gap, and `scripts/check-api-url-guard.selftest.mjs` with one mutation per gap (a fixture config with that new rule removed or reverted) that must turn the check red.
- Commit raw red evidence: the current guard run against crafted snippets per gap (gets through), before the rules are added.

## Capabilities

### New Capabilities

(none)

### Modified Capabilities

- `api-origin-url-resolution`: the "New root-relative API URLs are rejected by the lint gate" requirement gains scenarios for the three closed gaps.

## Impact

- `eslint.config.cjs` (repo root), `scripts/check-api-url-guard.mjs`, `scripts/check-api-url-guard.selftest.mjs`.
- No production source change is expected (the planning enumeration found zero current sites for gaps 2 and 3 and only `config/env.ts` for gap 1); if lint finds any, each is decided in design.md.
- Pre-commit and CI already run both check scripts; no wiring change.
