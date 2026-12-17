# HEL-1025: Connector test-connection surfaces raw upstream error bodies in the UI

## Description

Follow-up from HEL-1022 (skeptic non-blocking finding). **Pre-existing**, not introduced by that work.

Testing a connector surfaces `result.error` verbatim to the user. When the upstream returns an HTML error page, the
entire document body ends up in the UI — observed during HEL-1022 review: a real upstream failure put a raw 301 HTML
document into a toast.

Both presentation paths do this:

* `TestConnectionAffordance` — `setError(result.error ?? …)` inline
* the folded ActionsMenu path below 1100px — same value via the toast channel

The toast clamps to roughly 340×127 so it does not take over the viewport, which is why this is low severity rather
than a visual break. But it is unreadable, leaks upstream response internals into the UI, and tells the user nothing
actionable.

## Fix

Normalize connector test-connection failures into a human-readable message before they reach any presentation layer.
Preserve the detail somewhere useful (log, expandable detail, or copyable diagnostics) rather than discarding it — an
operator debugging a misconfigured base URL genuinely needs the status code and a hint of the body.

Consider whether this normalization belongs in the service layer so every consumer inherits it, rather than at each
call site.

## Acceptance criteria

* An upstream HTML/non-JSON error body never renders verbatim in a toast or inline error.
* The user-visible message states what failed and, where known, why (DNS, TLS, status code, timeout).
* Underlying detail remains available for debugging.
* Both the inline (≥1100px) and folded-menu (<1100px) paths use the same normalized message.

## Premise validation (orchestrator, 2026-12-17, main bc6eafd4b)

Verdict: minor-staleness. Since filing, HEL-1841/HEL-1877 cap the REST driver's non-2xx error text at
`HTTP <code>: <first 500 code points of the body> … [truncated]` (`RemoteErrorText.cap`, `RestResponseReads.errorText`),
so the whole document no longer arrives, but up to 500 characters of raw HTML still reach the toast and the inline
error. Every transport failure of a REST test (DNS, TLS, refused, timeout) collapses to the bare `Request failed`
(`RestRequestIssuer.issueTest`). Both presentation paths named above still exist: `TestConnectionAffordance.tsx`
(inline, reused by `ConnectorRow`) and `ConnectorsPage.handleTestConnectionFromMenu` (toast). Full evidence:
`.concertino/runs/HEL-1025/evidence/premise-validation.md` in the main checkout.
