## MODIFIED Requirements

### Requirement: Engine-loaded head sample endpoint

The system SHALL expose `GET /api/data-sources/:id/sample`, which loads the source's rows exactly as a pipeline run
loads them (including REST/SQL flattening and the engine's value typing) and returns at most the first 1,000 of them,
in engine order, with `capturedAt` (ISO-8601 server time of the read), `sourceRowCount`, `truncated` and `live`.
It SHALL support `dataset`, `csv` (uploaded or URL-backed), `rest_api`, `sql`, `text` and `pdf` sources, and SHALL
respond `400` for `image` sources. It SHALL NOT write to the source or persist anything.

For a source of a kind that is billed per read, the endpoint SHALL read it only when the request carries `load=true`,
and SHALL otherwise answer `409` with code `SOURCE_READ_BILLED` (see `billed-source-reads`). `load` SHALL have no effect for other kinds.

#### Scenario: Static source under the cap
- **WHEN** the owner requests the sample of an uploaded CSV with 412 rows
- **THEN** the response is `200` with 412 rows, `sourceRowCount` 412, `truncated` false and `live` false

#### Scenario: Static source over the cap
- **WHEN** the owner requests the sample of an uploaded CSV with 12,431 rows
- **THEN** the response carries the first 1,000 rows in file order, `sourceRowCount` 12,431 and `truncated` true

#### Scenario: Live source whose total is unknown
- **WHEN** a `sql` or `rest_api` read is truncated at 1,000 rows and the driver did not observe a total
- **THEN** `truncated` is true, `sourceRowCount` is present with the value `null`, and `live` is true

#### Scenario: Engine row shape
- **WHEN** a `rest_api` source returns nested JSON objects
- **THEN** the sample rows equal the rows a pipeline run loads for that source (flattened the same way), not the
  raw response JSON

#### Scenario: Lossless value classes
- **WHEN** a sampled cell is a JVM integral or a non-finite double
- **THEN** it is encoded as `{"$int": n}`, `{"$long": "n"}` or `{"$double": "NaN" | "Infinity" | "-Infinity" | "-0.0"}`,
  and every other number is a plain JSON number meaning a double

#### Scenario: URL-backed read applies the run's URL checks
- **WHEN** a URL-backed CSV source's URL resolves to a blocked (private) host
- **THEN** the sample fails with `502` exactly as a run's read of that source fails, and no request reaches the host

#### Scenario: Source read fails
- **WHEN** the live source cannot be read for an upstream reason (not a read-limit refusal)
- **THEN** the response is `502` with a curated message that contains no row contents and no credentials

#### Scenario: Source read refused by a read limit
- **WHEN** the sample's read of the source is refused by a configuration or data read limit (for example a stored
  `rowCap` outside the allowed range, a body over the source's body limit, or a body with too many JSON values)
- **THEN** the response is `422` with the curated limit message naming the source, not `502`

#### Scenario: Source read refused because the server is busy
- **WHEN** the sample's read is refused because the instance's read pool or the account's concurrent-read slots stay
  full for the bounded wait
- **THEN** the response is `503` with a `Retry-After` header and the curated busy message naming the source

#### Scenario: Billed source without load
- **WHEN** the owner requests the sample of a BigQuery source without `load=true`
- **THEN** the response is `409` with code `SOURCE_READ_BILLED` and BigQuery receives no request
