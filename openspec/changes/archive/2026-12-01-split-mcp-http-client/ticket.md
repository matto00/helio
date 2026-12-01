# HEL-1913: Split helio-mcp httpClient.ts (~555 lines): attempt/timeout handling and error classes into their own modules

## Description

origin_kind: followup
origin_ticket: HEL-1163

`helio-mcp/src/httpClient.ts` is about 555 lines after HEL-1163, above the CONTRIBUTING size guideline. Move the attempt and timeout handling, and the error classes, into their own modules. This is a behaviour-preserving refactor.

(Premise check at b781a1939: the file is now 603 lines; HEL-1911 added `HelioBodyReadError`, HEL-1912 added `LONG_REQUEST_TIMEOUT_SECONDS` and the per-call `HelioRequestOptions`.)

## Acceptance criteria

* No behaviour change: the existing helio-mcp suites pass unchanged, run from the repo root.
* Each new module is under the size guideline.

## Driver brief (binding for this run)

* The existing helio-mcp suites pass UNEDITED, run from the REPO ROOT; record before/after per-file and total test counts, which must be equal; list the suites.
* Imports elsewhere may change only where a moved symbol is imported; prefer re-exporting from httpClient.ts so callers and tests stay unedited. If a test must change even only its import path, escalate first.
* Red proof: mutations inside the moved code that the unedited suites catch (recorded, never committed). The mutation set includes one against HEL-1904's userinfo masking chokepoint and one against HEL-1911's own-abort checks.
* CONTRIBUTING refactor discipline: structural only; any behaviour difference found becomes an escalation, not a silent fix.
* Add no "credential" word under helio-mcp/src (`CredentialSurfaceEnumerationSpec`).
* Do not touch config.ts, httpConfig.ts, helioApi.ts or the README (sibling lanes HEL-1917, HEL-1927).
