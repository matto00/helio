## MODIFIED Requirements

### Requirement: Source creation warns that runs will be truncated
When a source is created and schema inference actually observed more rows than the source's effective row cap, the
create response SHALL carry a `rowCapNotice` advising that runs over this source will read only the first
effective-cap rows. This is a forward-looking advisory about run behaviour; source creation itself applies no run row cap.

The observed row count SHALL be carried out of inference on the existing inference result rather than obtained by issuing a second fetch. A connector kind whose inference cannot observe the true row count SHALL report no observed count, and SHALL therefore emit no advisory rather than a guess, with one exception: a `gcs` or `s3` source with `objectMatch` reads for inference exactly what a run reads, so when that read proves that rows (one past the cap) or objects were left out, the create response SHALL carry a `rowCapNotice` that says so and states no total.

#### Scenario: REST creation over a large source advises
- **WHEN** a REST source with no `rowCap` is created and inference observes 3303 rows
- **THEN** the create response carries a `rowCapNotice` naming 3303 and the 1000-row run cap

#### Scenario: REST creation under an overridden cap is silent
- **WHEN** a REST source with `rowCap: 5000` is created and inference observes 3303 rows
- **THEN** the create response carries no `rowCapNotice`

#### Scenario: REST creation under the cap is silent
- **WHEN** a REST source is created and inference observes 250 rows
- **THEN** the create response carries no `rowCapNotice`

#### Scenario: SQL creation emits no advisory
- **WHEN** a SQL source is created
- **THEN** the create response carries no `rowCapNotice` — SQL inference samples at most 100 rows and cannot observe the true total

#### Scenario: A multi-object source that leaves something out advises
- **WHEN** an `s3` source with `objectMatch: prefix` and no `refreshMode` is created over 250 objects, or over objects holding more rows than its cap
- **THEN** the create response carries a `rowCapNotice` naming the cut that applies and no invented total

### Requirement: Objects left out of a multi-object read are truncation
A read of a `gcs` or `s3` source that left matching objects out because of the object-count, total-size or listing bound
SHALL be reported as a truncated read on every surface that reports the row cap: `sourceTruncated: true`, a
`truncatedReads` entry carrying `objectsRead` (how many objects were read), and a `truncationNotice` clause that names the
source, says how many objects and how many rows were read, states the bounds, says that matching objects may have been left
out and that the total is not known. The clause SHALL NOT blame the row cap. When the row cap also cut the read, the row-cap clause SHALL
be used and `objectsRead` omitted. The signal SHALL survive in the stored run record; records written before it SHALL still
decode. A marker driven only by the truncated flag SHALL NOT name the row cap as the cause.

#### Scenario: Objects left out, rows under the cap
- **WHEN** a run reads a source without `refreshMode: newest` that matches 250 one-row objects
- **THEN** the run reports `sourceTruncated: true` with `objectsRead: 200` and a notice about objects, not rows, and the
  run record read back later reports the same

#### Scenario: Every object read
- **WHEN** a run reads a source that matches 3 objects under the row cap
- **THEN** the run reports `sourceTruncated: false`

#### Scenario: A newest source leaves nothing out
- **WHEN** a run reads a `refreshMode: newest` source whose prefix matches 250 objects, the newest under the row cap
- **THEN** the run reports `sourceTruncated: false` and no `objectsRead`
