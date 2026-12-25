## Standing Constraints

- [C1] Never read, print or search an env file, `.concertino.env` or `.claude/settings.local.json`; never dump an environment.
- [C2] No migration, no flag change, no real bucket or credential. Every test server binds port 0 on loopback.
- [C3] Red run output is saved by the runner itself and committed as `.txt` before the code it covers.
- [C4] Any file this change grows past 400 lines is split in this change.

## 1. Pin today, then red

- [x] 1.1 Guards that pass on main: stored configs of both kinds (single, prefix, glob) re-encode byte for byte; single-object request lists; `same`-mode refresh (single and prefix, both vendors): schema updated on the same source row, and a failed refresh leaves the stored schema unchanged; a failed run leaves the last good run's output. Name any that already exist instead of repeating them
  - Already existing: single-object config bytes and request lists, `ObjectStorageSingleObjectGuardSpec`. Added: `ObjectSourceStoredConfigGuardSpec`, `ObjectSourceRefreshGuardSpec`, `ObjectSourceRunGuardSpec` (S3 only: the run engine is shared). Output: `red-evidence/guards-on-main.txt`.
- [x] 1.2 Red: newest selection, listing bound, times, config validation and preview field, for GCS and S3 over the stubs
  - `red-evidence/backend-newest-red.txt` (committed before the code). `red-evidence/frontend-newest-red.txt`: the hook refused that red commit (jest), so it is committed with the frontend code.

## 2. Backend

- [x] 2.1 `ObjectRefreshMode` (parse, validate against `objectMatch`); `refreshMode` in both domain configs, payloads (`same` stored as absent), codecs and create checks
- [x] 2.2 `ObjectRef.written`: GCS `timeCreated`, S3 `LastModified`, one strict parser
- [x] 2.3 `ObjectSelection`: one shared page walk; `newest` over the whole listing with the tie rule and `NewestNotCertain`
- [x] 2.4 `ObjectReadPlan` mode through test, infer, fetch and preview; `The newest object: ` prefix; row-cap notice text; messages registered as limit errors; reused union advice ("match fewer objects", timeout, budget, cells) reads right for one newest object
- [x] 2.5 `FetchOutcome.newestObject` and the preview response's `newestObject`; nothing on the run path

## 3. Tests

- [x] 3.1 Rule: latest time wins against name order; tie by name (byte order, a non-ASCII key included); re-uploaded old file; metadata-only change on GCS (`updated` later, `timeCreated` older); folder keys and zero-byte objects never win
- [x] 3.2 Whole listing: newest on page 10 is found; more than 201 matches do not stop it; an 11th page is `NewestNotCertain` with no media request, also when nothing matched; empty prefix is `NoMatch`
- [x] 3.3 Newest object with an unknown extension, over the size cap, refused or replaced after the listing (404/412): error, and no request for another object
- [x] 3.4 Times: missing, malformed, offset, impossible date, duplicate S3 element; ignored by a union, refused by newest; a skipped placeholder's bad time is no error
- [x] 3.5 Every path (test, infer, create, refresh, preview, sample, run) picks the same object, both vendors; no-new-object refresh stores the same schema; a new object changes it
- [x] 3.6 A run over a newest source whose new file lost a column a step names: pin the outcome
  - A `select` naming the vanished column: the run succeeds and the column is absent.
- [x] 3.7 The object key appears in the preview response only: not in errors, run records, sample or logs
- [x] 3.8 Mutations with kept output: tie direction, early stop left in, bound ignored, next-newest fallback, `updated` for `timeCreated`

## 4. Frontend

- [x] 4.1 `ObjectPathFields` "Of these, read" select and hints; both forms' payloads; types; location text
- [x] 4.2 `SourceDetailPanel`: Preview for `gcs` and `s3`, and the "Read <key>, written <time>" line as its own small component; one state with the rows, cleared on failure and source change; a late answer for another source is ignored, with a test
- [x] 4.3 Jest for forms, texts and panel; e2e form, list and detail at 1280 and 390 px, light and dark, with a stubbed preview answer; look at one single-object preview with nested JSON (it shows raw rows, as the endpoint returns them today)

## 5. Contract and docs

- [x] 5.1 `schemas/` for both source responses (and create requests if they name these fields); API contract skill (`refreshMode`, `newestObject`, errors); `helio-mcp` preview type
- [x] 5.2 Connectors README: modes, the rule and its cases (re-upload, copy onto itself, multipart, tie, an empty newest file is skipped), permission, bound, changing columns, boundary with HEL-428/HEL-606; update the `ObjectSelection` seam sentence
  - The list permission is in the README's "Prefix and glob sources" section, which the newest mode shares.
- [x] 5.3 Edit the `## Purpose` of `openspec/specs/gcs-source-connector/spec.md` and `openspec/specs/s3-source-connector/spec.md` directly (a delta cannot): "reads one object, every object under a prefix or matching a glob, or only the newest of those"
