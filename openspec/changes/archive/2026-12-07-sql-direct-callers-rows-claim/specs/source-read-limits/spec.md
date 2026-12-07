## ADDED Requirements

### Requirement: The SQL driver's direct reads claim from the rows pool before they connect

Every read the SQL driver makes outside an engine loader unit (schema refresh, source preview, SQL infer,
`analyze-proposal`'s inline SQL roots, the create-time schema fetch of a SQL source on every route that creates one, the
config-edit schema fetch, and the inline-root schema dry run of proposal validate and apply and the patch-set pipeline
resolver) SHALL be its own request-bound loader unit: it SHALL claim its estimate (the driver reserve plus the per-row
SQL claim, never past the per-read budget) from the per-instance source rows pool before it acquires a connection,
while it holds nothing, waiting at most the request claim budget counted from the start of THAT read, and SHALL release
everything when the read returns. A claim still unable to fit at that bound SHALL fail the read with the curated busy
message, and no connection SHALL be attempted for it. Refresh, source preview, SQL infer and `analyze-proposal` SHALL
answer `503` with `Retry-After` and the message. `POST /api/sources` and the config edit SHALL save and carry the
message as `fetchError`. The SQL connection test runs only a probe and keeps no rows, so it SHALL take no claim.

Stated residuals, which narrow the requirements "The rows source reads keep are bounded per instance" and "A read-limit
refusal answers one status on every source-reading route" for these reads until a follow-up changes them:

- A request that makes several direct SQL reads (proposal validate and apply, patch-set preview and apply,
  `POST /api/pipelines` with several inline SQL roots, an assistant turn with several tool calls) gives each read its
  own claim budget, so their waits can add past the server's request timeout; the clause that a load awaited by an
  HTTP request waits less than that timeout does not hold for such a request as a whole.
- A busy refusal of an inline-root read is not a `503` and the inline-root shapes do not all carry the message:
  proposal validate and patch-set preview (and refinement) answer success with no busy signal unless an Output's field
  mapping depends on that root, which is then refused with the existing `400` naming the root's schema read; proposal
  apply answers `201` with a blocked run carrying the message; `POST /api/pipelines`, `POST /api/pipelines/:id/roots`
  and patch-set apply save the source with an empty schema and drop the message.

#### Scenario: A SQL refresh against a full rows pool answers 503 without connecting

- **WHEN** a client refreshes a SQL source's schema while the source rows pool stays full past the claim budget
- **THEN** the response is `503` with `Retry-After` and the curated busy message, before the server's request timeout,
  and no connection was attempted for the read

#### Scenario: Source preview, SQL infer and analyze-proposal answer 503 the same way

- **WHEN** a SQL source preview, a SQL infer or an `analyze-proposal` with an inline SQL root runs while the pool stays
  full
- **THEN** each answers `503` with `Retry-After` and the curated busy message, and no connection was attempted

#### Scenario: Create and config edit keep their shape with the busy message

- **WHEN** a SQL source is created through `POST /api/sources`, or its config is edited so its schema is re-read,
  while the pool stays full
- **THEN** the source is saved, the response carries the curated busy message as `fetchError`, and no connection was
  attempted for the read

#### Scenario: Proposal validate gives no busy signal unless an Output depends on the root

- **WHEN** a proposal with one inline SQL root is validated while the pool stays full
- **THEN** it answers `200` valid when no Output's field mapping depends on that root, and `400` naming the root's
  schema read when one does; no connection was attempted for the read

#### Scenario: Proposal apply records a blocked run

- **WHEN** a proposal with an inline SQL root is applied while the pool stays full
- **THEN** it answers `201` with a blocked run carrying the curated busy message, and no connection was attempted

#### Scenario: Pipeline create drops the message

- **WHEN** `POST /api/pipelines` creates a pipeline with an inline SQL root while the pool stays full
- **THEN** the pipeline and source are saved, the source has an empty schema, the response carries no busy message,
  and no connection was attempted

#### Scenario: The connection test takes no claim

- **WHEN** a SQL connection test runs while the pool is full
- **THEN** it answers as it does today, without waiting on the pool
