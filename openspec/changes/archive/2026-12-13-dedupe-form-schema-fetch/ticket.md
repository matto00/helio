# HEL-2113: Dashboard load fetches each form's source schema twice

## Description

Found while delivering HEL-2109. Each dashboard load calls `GET /api/data-sources/:id/schema` twice for each form
panel: 4 calls for a dashboard with 2 forms. That makes it the largest single source of a page load's `/api` requests.
Every request counts against the per-user `/api` rate limit (120 per 60 s), and HEL-2109's flake came from exactly
that budget running out.

## Acceptance criteria

* Find both call sites. For example: the form panel and a hook or slice both fetch, or a StrictMode double effect.
* Each form's schema is fetched at most once per dashboard load, and a refetch only happens when the data actually
  changes.
* Prove it with a request count, red before the fix and green after, on a dashboard with 2 or more forms.
* Behaviour is unchanged for owners and editors, including a counter form and a form whose source was deleted.

## Driver notes (claims to verify)

* Count both `GET /api/data-sources/:id/schema` (owner) and `GET /api/panels/:id/form-schema` (non-owner editor).
* A StrictMode-only (dev build) double is not the bug: the production build is the measure.
* HEL-2101 and HEL-2103 run in other lanes; merge main before the final gate.
