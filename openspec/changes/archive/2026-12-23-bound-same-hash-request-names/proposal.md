## Why

HEL-2212 bounded names that share one `String` hash code in data Helio reads, and left Helio's own request bodies out
(its design, D8). A caller can still send thousands of same-hash names in a source's REST headers or parameters, a
rename or cast config, a step's column list, a dataset schema or a form config. Turning those into Scala hashed
collections is quadratic: about 0.9 s of backend CPU per request at 16,000 names, on a thread nothing interrupts, and
the stored config pays it again on every read and run.

## What Changes

- Writes refuse more than `SourceReadLimits.MaxSameHashNames` (8) different names with one hash code in any
  caller-chosen name collection of a request body: the route's existing status and error shape for a bad config or
  body (`400`, or `422` on step-config writes), no name quoted.
- The decoders that build these collections (on write and on stored reads) stop building a degrading hashed map before
  the check, and stored reads of existing rows never start failing.
- Name lists from configs stop going through Scala mutable hashed collections (`distinct`, `groupBy`, `mutable.*`),
  which are slow on names that only share a bucket (HEL-2212 D8a), using `DistinctNames` / `java.util` collections.
- The helio-api-contract skill records the new refusal.

## Capabilities

### New Capabilities

- `request-name-limits`: how Helio bounds caller-chosen names in request bodies (same-hash refusal, message, where).

### Modified Capabilities

(none)

## Impact

- Backend only: source config protocols/codecs, step config codecs and the step write path, output field mapping
  validation, dataset schema edit, form panel config, draft-preview frames, proposal/patch-set bodies.
- No migration, no frontend change, no new dependency.

## Non-goals

- Cell values (HEL-2222 owns them) and names read from sources (HEL-2212).
- A body-wide JSON pre-scan of every route (see design.md D2 for why not).
- Pre-existing stored configs that already hold such names are decoded safely but not rewritten or refused.
