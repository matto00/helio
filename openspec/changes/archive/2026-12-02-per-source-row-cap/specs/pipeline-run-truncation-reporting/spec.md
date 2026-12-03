## MODIFIED Requirements

### Requirement: The run row cap is reported, never silently applied
A pipeline run SHALL report whether its primary source read was truncated by that source's effective row cap. The cap
is a memory bound and remains in force: the default is 1000, and a source may set its own `rowCap` only within the hard
ceiling defined by the `source-read-limits` capability. Raising a cap changes where truncation happens, never whether
it is reported.

A run that was truncated SHALL be distinguishable from a run that was not, at every surface listed in this capability, without the caller inspecting row counts and inferring.

`sourceTruncated` SHALL be true when **any** source read performed by the run was truncated, including a secondary source read by a `join`, `union` or `lookup` step. The run SHALL NOT report `sourceTruncated: false` when a secondary source was truncated — reporting completeness the run cannot support is a worse failure than reporting nothing.

`sourceAvailableRowCount` SHALL describe the **primary** source only, and its documentation SHALL say so. Per-source detail SHALL be carried by `truncatedReads`, one entry per truncated read, each naming the data source, the rows read, the available total when one was measured, and the row cap applied to that read.

#### Scenario: A source larger than the cap reports truncation
- **WHEN** a pipeline runs over a REST source with no `rowCap` whose response contains 3303 rows
- **THEN** the run result reports `sourceTruncated: true`, `sourceAvailableRowCount: 3303`, and `sourceRowCount: 1000`

#### Scenario: A source smaller than the cap reports no truncation
- **WHEN** a pipeline runs over a source containing 250 rows
- **THEN** the run result reports `sourceTruncated: false` and omits `truncationNotice`

#### Scenario: A source exactly at the cap is not reported as truncated
- **WHEN** a pipeline runs over a source containing exactly as many rows as its effective row cap
- **THEN** the run result reports `sourceTruncated: false` — the cap being reached is not by itself evidence that rows were discarded

#### Scenario: A truncated union right-hand source is reported
- **WHEN** a pipeline's `union` step reads a secondary source larger than its row cap, while the primary source is under its cap
- **THEN** the run result reports `sourceTruncated: true` and `truncatedReads` contains an entry naming that secondary source

#### Scenario: A truncated join or lookup source is reported
- **WHEN** a pipeline's `join` or `lookup` step reads a secondary source larger than its row cap
- **THEN** the run result reports `sourceTruncated: true` rather than `false`

#### Scenario: The run row cap is unchanged
- **WHEN** this capability is implemented
- **THEN** a source with no `rowCap` is still capped at exactly 1000 rows

### Requirement: The truncation notice states the consequence, not just the fact
When a run was truncated, the run result SHALL carry a human- and agent-readable `truncationNotice` composed server-side. The notice SHALL state how many rows were read, SHALL state the available total when one was measured, SHALL explicitly say the total is not known when none was measured, and SHALL state that results derived from the run describe only the partial population.

Each read's clause SHALL name the row cap that was applied to that read, interpolated from the read's recorded cap rather than a literal, so the message cannot desynchronise from the behaviour. A read truncated at the default cap SHALL produce exactly the wording it produced before per-source caps existed.

A notice that reports truncation without saying how many rows were read does not satisfy this requirement.

#### Scenario: Notice when the total is known
- **WHEN** a run read 1000 of 3303 available rows from a source with no `rowCap`
- **THEN** `truncationNotice` names both 1000 and 3303, names the 1000-row run cap, and states that filters, sorts, and aggregates from this run describe only the partial population

#### Scenario: Notice at an overridden cap
- **WHEN** a run read 5000 of 11000 available rows from a source with `rowCap: 5000`
- **THEN** `truncationNotice` names the 5000-row run cap and does not name 1000

#### Scenario: Notice when the total is unknown
- **WHEN** a run read 1000 rows from a SQL source proven to have more
- **THEN** `truncationNotice` names 1000, states that more rows exist and that the total is not known, and does not name any number as the available total

#### Scenario: No notice on a complete run
- **WHEN** a run was not truncated
- **THEN** `truncationNotice` is absent from the response body

### Requirement: Source creation warns that runs will be truncated
When a source is created and schema inference actually observed more rows than the source's effective row cap, the
create response SHALL carry a `rowCapNotice` advising that runs over this source will read only the first
effective-cap rows. This is a forward-looking advisory about run behaviour; source creation itself applies no run row cap.

The observed row count SHALL be carried out of inference on the existing inference result rather than obtained by issuing a second fetch. A connector kind whose inference cannot observe the true row count SHALL report no observed count, and SHALL therefore emit no advisory rather than a guess.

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

## ADDED Requirements

### Requirement: Each truncated read carries the cap that was applied
Every `truncatedReads` entry, in the live run result and in persisted run history (including the single-run record
read), SHALL carry `rowCap`: the effective row cap applied to that read. A run truncated at an overridden cap SHALL
therefore be distinguishable from one truncated at the default. A persisted entry written before this field existed
SHALL be read back with `rowCap` equal to the default cap (every cap was the default then), and its notice SHALL be
recomposed with that value.

#### Scenario: Live and persisted entries carry the effective cap
- **WHEN** a run truncates a source with `rowCap: 2000` and the run history is reloaded
- **THEN** the live result's and the persisted record's `truncatedReads` entries for that source both carry `rowCap: 2000`, and the persisted notice names the 2000-row cap

#### Scenario: A legacy persisted entry reads as the default
- **WHEN** a persisted run record's truncation entry has no `rowCap` key
- **THEN** the record is served with `rowCap: 1000` and its notice names the 1000-row cap
