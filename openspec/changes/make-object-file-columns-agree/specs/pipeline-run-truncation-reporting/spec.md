## MODIFIED Requirements

### Requirement: Source creation warns that runs will be truncated
When a source is created and schema inference actually observed more rows than the source's effective row cap, the
create response SHALL carry a `rowCapNotice` advising that runs over this source will read only the first
effective-cap rows. This is a forward-looking advisory about run behaviour; source creation itself applies no run row cap.

The observed row count SHALL be carried out of inference on the existing inference result rather than obtained by issuing a second fetch. A connector kind whose inference cannot observe the true row count SHALL report no observed count, and SHALL therefore emit no advisory rather than a guess, with one exception: a `gcs` or `s3` source, with or without `objectMatch`, reads for inference exactly what a run reads, so when that read proves that rows (one past the cap) or objects were left out, the create response SHALL carry a `rowCapNotice` that says so and states no total.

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

#### Scenario: A one-file source longer than its row cap advises
- **WHEN** a `gcs` source without `objectMatch` is created over a file holding more rows than its cap
- **THEN** the create response carries a `rowCapNotice` naming the cap, saying that a column that starts later is not listed, and stating no total
