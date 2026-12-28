# pipeline-run-truncation-reporting Specification

## Purpose
Defines how a pipeline run detects that its source read was capped by the run row limit or covers only the newest rows of a source that dropped older ones, and what every caller-facing surface — the run-result API body, the MCP `run_pipeline` tool, the pipeline detail UI, and REST source creation — must report so that a truncated result is never mistaken for a complete one.

## Requirements

### Requirement: The run row cap is reported, never silently applied
A pipeline run SHALL report whether its primary source read was truncated by that source's effective row cap, or by the
object bounds of a multi-object read ("Objects left out of a multi-object read are truncation"). The cap
is a memory bound and remains in force: the default is 1000, and a source may set its own `rowCap` only within the hard
ceiling defined by the `source-read-limits` capability. Raising a cap changes where truncation happens, never whether
it is reported.

A run that reads a webhook source in `incremental` mode which had dropped older rows (see `incremental-source-sync`) SHALL also report
partial data, although it read every row the source holds: `sourceTruncated` SHALL be true and `truncatedReads` SHALL hold an entry for
that source carrying `olderRowsDropped`, the number of rows dropped, and no available total.

A run that was truncated SHALL be distinguishable from a run that was not, at every surface listed in this capability, without the caller inspecting row counts and inferring.

`sourceTruncated` SHALL be true when **any** source read performed by the run was truncated, including a secondary source read by a `join`, `union` or `lookup` step. The run SHALL NOT report `sourceTruncated: false` when a secondary source was truncated — reporting completeness the run cannot support is a worse failure than reporting nothing.

`sourceAvailableRowCount` SHALL describe the **primary** source only, and its documentation SHALL say so. Per-source detail SHALL be carried by `truncatedReads`, one entry per truncated read, each naming the data source, the rows read, the available total when one was measured, and the row cap applied to that read.

#### Scenario: A source larger than the cap reports truncation
- **WHEN** a pipeline runs over a REST source with no `rowCap` whose response contains 3303 rows
- **THEN** the run result reports `sourceTruncated: true`, `sourceAvailableRowCount: 3303`, and `sourceRowCount: 1000`

#### Scenario: A source smaller than the cap reports no truncation
- **WHEN** a pipeline runs over a source containing 250 rows, all of which are read, and that has dropped no older rows
- **THEN** the run result reports `sourceTruncated: false` and omits `truncationNotice`

#### Scenario: A source that dropped older rows reports partial data
- **WHEN** a pipeline runs over a webhook source that holds 250 rows and has dropped 5 older ones
- **THEN** the run result reports `sourceTruncated: true`, `sourceRowCount: 250`, no `sourceAvailableRowCount`, and a `truncatedReads`
  entry for that source with `olderRowsDropped: 5`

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

### Requirement: A connector reports an available-row count only when it measured one
A connector SHALL report an available-row count only when that count was actually observed. A connector that can prove truncation without knowing the total SHALL report truncation with **no** available-row count rather than reporting an inferred, estimated, or saturation-derived number.

#### Scenario: REST reports an exact available-row count
- **WHEN** a REST connector parses a response body into N rows and returns the first `maxRows` of them
- **THEN** it reports `availableRowCount = Some(N)` and `truncated = N > maxRows`

#### Scenario: SQL proves truncation without claiming a total
- **WHEN** a SQL connector is asked for `maxRows` rows and the database returns more than `maxRows` rows to its `maxRows + 1` probe
- **THEN** it reports `truncated = true` and `availableRowCount = None`, and returns exactly `maxRows` rows

#### Scenario: SQL returning fewer than the probe size is complete
- **WHEN** a SQL connector's `maxRows + 1` probe returns `maxRows` or fewer rows
- **THEN** it reports `truncated = false`

#### Scenario: Uncapped source kinds never report truncation
- **WHEN** a pipeline runs over a static, CSV, text, PDF, or image source
- **THEN** the run reports `sourceTruncated: false` and no available-row count — the engine applies no run row cap to these kinds

### Requirement: The truncation notice states the consequence, not just the fact
When a run was truncated, the run result SHALL carry a human- and agent-readable `truncationNotice` composed server-side. The notice SHALL state how many rows were read, SHALL state the available total when one was measured, SHALL explicitly say the total is not known when a read left rows unread and none was measured, and SHALL state that results derived from the run describe only the partial population.

The clause of a read of a source that had dropped older rows (its entry carries `olderRowsDropped`) SHALL instead say that the source keeps only its newest rows, how many rows the run read and how many older rows have been dropped. It SHALL name no row cap and no unknown total, because the run read every row the source holds.

The clause of each read that the row cap cut SHALL name the row cap that was applied to that read, interpolated from the read's recorded cap rather than a literal, so the message cannot desynchronise from the behaviour. A read truncated at the default cap SHALL produce exactly the wording it produced before per-source caps existed. The clause of a read cut by an object bound (its entry carries `objectsRead`) SHALL name those bounds instead, as "Objects left out of a multi-object read are truncation" requires.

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

#### Scenario: Notice when objects were left out
- **WHEN** a run read 200 objects holding 1234 rows from a source that matches 250 objects, with a row cap of 5000
- **THEN** `truncationNotice` names 200 objects and 1234 rows, says the total is not known, and does not name a row cap

#### Scenario: Notice when older rows had been dropped
- **WHEN** a run read the 10,000 rows of a webhook source named "events" that has dropped 1,234 older rows
- **THEN** `truncationNotice` says that "events" keeps only its newest rows, that the run read 10,000 and that 1,234 older rows have been
  dropped, names no row cap, does not say a total is unknown, and states that results describe only the partial population

#### Scenario: No notice on a complete run
- **WHEN** a run was not truncated
- **THEN** `truncationNotice` is absent from the response body

### Requirement: Truncation is visible at the MCP surface
The MCP `run_pipeline` tool result SHALL carry the run-wide truncation flag, the per-source truncated-read detail, the
primary source's row counts, and the truncation notice. The tool's own description SHALL describe the returned
truncation fields rather than promising an unqualified row count.

An agent reading only the tool result, without access to the raw HTTP body, SHALL be able to tell a truncated run from
a complete one, and SHALL be able to identify **which** source was truncated and by how much without parsing prose.

**No two truncation fields of different scope SHALL be presented under names that do not distinguish their scope.**
The result's scalar row counts describe the **primary** source only and SHALL be named so that this is evident from
the field name alone; the truncation flag is **run-wide** (true when any read, primary or secondary, was truncated).
A result SHALL NOT present a run-wide truncation flag alongside unqualified fields named `availableRowCount` and
`sourceRowCount`, because a caller comparing that pair on a secondary-source truncation reads equal values and
concludes nothing was lost. Renaming those scalars does not by itself prove completeness; the run-wide flag together
with a non-empty `truncatedReads` is the signal that rows were lost, and the scope-qualified names exist so the
scalars cannot contradict it.

Per-source detail SHALL be carried by `truncatedReads`, one entry per truncated read, each naming the data source, the
rows read, and the available total when one was measured. `truncatedReads` SHALL be present and empty — never absent —
on a complete run, so an agent can branch on its length without distinguishing empty from missing.

The tool's description SHALL state what each returned row count is scoped to, and SHALL state that the truncation flag
is run-wide.

#### Scenario: MCP result distinguishes a truncated run
- **WHEN** an agent calls `run_pipeline` on a pipeline whose source exceeds the cap
- **THEN** the returned object carries `truncated: true`, the primary source's available-row count, the notice text,
  and a `truncatedReads` entry for that source

#### Scenario: MCP result on a complete run carries no truncation claim
- **WHEN** an agent calls `run_pipeline` on a pipeline whose source is under the cap
- **THEN** the returned object carries `truncated: false`, an empty `truncatedReads`, and no notice

#### Scenario: A secondary-source truncation is not readable as a complete run
- **WHEN** an agent calls `run_pipeline` on a pipeline whose primary source is under the cap and whose `lookup`,
  `join` or `union` secondary source exceeds it
- **THEN** the returned object carries `truncated: true`, and `truncatedReads` contains exactly one entry, naming the
  secondary source with the rows read and the larger available total
- **AND** the returned object contains no field named `availableRowCount` and no field named `sourceRowCount`, so
  the equal-valued primary pair cannot be read as a run-wide statement

#### Scenario: The primary-scoped row counts are named for their scope
- **WHEN** any `run_pipeline` result is returned
- **THEN** the primary source's rows-read and available-row counts are carried under names that identify them as
  primary-scoped, and no field named `availableRowCount` sits at the top level of the result alongside the run-wide
  truncation flag

### Requirement: Truncation is visible in the pipeline UI
The pipeline detail UI SHALL display a warning when the most recent run was truncated, rendering the server-composed notice, and SHALL display nothing when the run was not truncated. The warning SHALL be visible without the user opening a raw response or a developer tool.

#### Scenario: Warning shown after a truncated run
- **WHEN** a user runs a pipeline whose source exceeds the cap
- **THEN** a truncation warning naming the rows read and the available total is visible on the pipeline detail page

#### Scenario: No warning after a complete run
- **WHEN** a user runs a pipeline whose source is under the cap
- **THEN** no truncation warning is rendered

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

### Requirement: Truncation survives the session that produced it
A run's truncation facts SHALL be persisted with the run record, not held only in client session state. After the
process, the browser session, and the Redux store that produced a run are all gone, a reader of the persisted record
SHALL still be able to tell that the run's row count is partial.

The persisted facts SHALL be sufficient to reconstruct the run-wide truncation flag, the primary source's
available-row count when one was measured, and the per-source truncated-read detail (data source name, rows read, and
available total when measured). Persisting only a boolean does not satisfy this requirement, because the notice cannot
then be reconstructed and a reader learns that something was lost without learning how much.

A persisted run SHALL NOT store a pre-rendered notice string. The notice SHALL be recomposed on read from the
persisted reads using the same single server-side composer that the live run result uses, so the persisted and live
surfaces cannot drift into two phrasings.

#### Scenario: A truncated run is still identifiable after a reload
- **WHEN** a pipeline whose source exceeds the run row cap is run, and the pipeline detail page is then reloaded from
  scratch with no prior Redux run state
- **THEN** the persisted run record read back from the server reports the run as truncated, names the rows read and
  the available total, and carries the same notice text the live run result carried

#### Scenario: The persisted notice is not a second phrasing
- **WHEN** the notice for a persisted truncated run is produced
- **THEN** it is produced by the same composer that produces the live run result's notice, from the persisted reads,
  and is byte-identical to the notice the live run returned

#### Scenario: A complete run persists a recorded, empty truncation signal
- **WHEN** a pipeline whose source is under the run row cap completes
- **THEN** the persisted run record reports the run as recorded-and-not-truncated, with per-source truncated-read
  detail present and empty rather than absent

### Requirement: An unrecorded truncation signal is never reported as complete
A run persisted before truncation facts were recorded SHALL be reported as **signal not recorded**, which is a
distinct state from **not truncated**. No read path and no rendered surface SHALL collapse the two, because doing so
re-creates the original defect for every historical row: an absent signal read as completeness is exactly the
plausible-looking number with nothing to distrust it.

A recorded run SHALL always carry present, non-null truncation detail. This SHALL hold for **every** persisted run
row that reaches a terminal status after this capability ships, including dry runs and failed runs, not only for the
successful-run write path — an unpopulated terminal row would make the unrecorded state ambiguous between "predates
recording" and "this write path was missed", which is precisely the ambiguity the state exists to remove.

A run row that has not reached a terminal status carries no truncation detail, because its truncation facts do not
yet exist. Such a row SHALL be identified by its status rather than by its truncation signal, and SHALL display no
row count, so it presents no number requiring qualification.

#### Scenario: A historical run reads as unrecorded, not as complete
- **WHEN** a run row persisted before this capability shipped is read back
- **THEN** it reports the truncation signal as not recorded, and does not report the run as not-truncated

#### Scenario: A non-terminal run carries no truncation signal and no row count
- **WHEN** a run row exists in a queued or running status
- **THEN** its truncation signal is absent, and it displays no row count for that absence to misqualify

#### Scenario: A newly recorded complete run is not unrecorded
- **WHEN** any run reaches a terminal status after this capability ships, truncated or not
- **THEN** its persisted truncation signal is recorded, never null

#### Scenario: A dry run records its truncation signal
- **WHEN** a dry run executes over a source exceeding the run row cap and is persisted to run history
- **THEN** its persisted truncation signal is recorded and reports the run as truncated, and the row count it renders
  in run history is marked partial

#### Scenario: A failed run records rather than omits its truncation signal
- **WHEN** a run fails and is persisted
- **THEN** its persisted truncation signal is recorded, never null, so it is not confusable with a run predating
  this capability

A failed run's recorded signal is `[]` (recorded-and-not-truncated) even when a truncated read was
observed before the failure occurred — this is a deliberate simplification, not a gap: a failed run never
persists a row count either, so there is no displayed number for a more precise per-read signal to
qualify, and reserving the richer detail for this one unobservable-on-any-surface case was judged not
worth a second code path. A future run of the SAME pipeline that succeeds still reports its own,
independently-observed truncation accurately.

### Requirement: A persisted row count is never displayed without its truncation context
Every surface that displays a persisted row count SHALL NOT display a truncated count bare, and SHALL NOT assert or
imply completeness for a run whose truncation signal was never recorded. A truncated count shown without its context
is the defect this capability exists to remove; an unrecorded count rendered as though it were verified complete is
the same defect displaced onto history.

Surfaces are NOT required to render an affirmative marker for the complete or the unrecorded state — rendering
nothing satisfies this requirement for both, because neither claims completeness. Only the truncated state requires
a positive affordance.

This applies at minimum to the pipeline detail footer's rows-written figure, the run history list's per-run row count,
and any pipeline list view showing a last-run row count. A truncated count SHALL be visually distinguishable from a
complete one without the reader hovering, expanding, or opening a developer tool, and the distinction SHALL NOT rely
on colour alone.

A run under the cap that read no source which had dropped older rows SHALL show no truncation indication — including for
historical rows, which render without a truncation warning and equally without any completeness claim.

**Layout scope (HEL-1579).** The paragraphs above and the scenarios below describe the phone layout (at or below 768px, the river view), which is unchanged. On desktop this applies to the header's rows written (with the Partial badge) and to the spine's per-step counts: when the shown counts come from the persisted run and `lastRunTruncated` is true, or from the in-session run and its result is source-truncated, the Steps heading carries the Partial badge and each count's accessible name ends ", partial (not all source data)".

#### Scenario: The detail footer marks a partial count after a reload
- **WHEN** the pipeline detail page is loaded fresh for a pipeline whose last run was truncated
- **THEN** the rows-written figure is rendered as partial, alongside the server-composed notice

#### Scenario: The run history list distinguishes truncated runs
- **WHEN** run history is opened for a pipeline with both a truncated and a complete run
- **THEN** the truncated run's row count is marked partial and the complete run's is not

#### Scenario: A complete run shows no truncation indication anywhere
- **WHEN** a pipeline whose every run was under the cap, and read no source that had dropped older rows, is displayed in
  the list table, the detail footer, and run history
- **THEN** no truncation indication is rendered on any of the three

#### Scenario: A historical run is not marked truncated
- **WHEN** a pipeline whose last run predates truncation recording is displayed
- **THEN** no truncation warning is rendered, and the count is not asserted to be complete either

#### Scenario: Desktop step counts carry the truncation context
- **WHEN** the persisted latest run was truncated and the spine shows its per-step counts
- **THEN** the Steps heading shows the Partial badge and each count's accessible name says it is partial

### Requirement: Each truncated read carries the cap that was applied
Every `truncatedReads` entry, in the live run result and in persisted run history (including the single-run record
read), SHALL carry `rowCap`: the effective row cap applied to that read. A run truncated at an overridden cap SHALL
therefore be distinguishable from one truncated at the default. A persisted entry written before this field existed
SHALL be read back with `rowCap` equal to the default cap (every cap was the default then), and its notice SHALL be
recomposed with that value. For a read of a source that had dropped older rows, `rowCap` is the number of rows that source
keeps; no cap cut the read, and its notice names none.

#### Scenario: A read of a source that dropped rows carries the number it keeps
- **WHEN** a run reads a webhook source that keeps up to 10,000 rows and has dropped older ones
- **THEN** the live and the persisted `truncatedReads` entries for that source carry `rowCap: 10000` and `olderRowsDropped`

#### Scenario: Live and persisted entries carry the effective cap
- **WHEN** a run truncates a source with `rowCap: 2000` and the run history is reloaded
- **THEN** the live result's and the persisted record's `truncatedReads` entries for that source both carry `rowCap: 2000`, and the persisted notice names the 2000-row cap

#### Scenario: A legacy persisted entry reads as the default
- **WHEN** a persisted run record's truncation entry has no `rowCap` key
- **THEN** the record is served with `rowCap: 1000` and its notice names the 1000-row cap

### Requirement: The web Add source forms show the creation advisory
When a source is created from the web Add source form for Google Sheets, REST or BigQuery and the create response carries
a `rowCapNotice`, the web UI SHALL show that text verbatim to the creator after the create succeeds. The text SHALL stay
visible until the creator dismisses it, so that closing the Add source modal cannot hide it. The ordinary confirmation
that the source was created SHALL still be shown. When the create response carries no `rowCapNotice`, the form SHALL
show nothing beyond what it shows today. The stored source SHALL NOT carry the advisory.

#### Scenario: REST create over the cap shows the advisory
- **WHEN** a REST source is created from the Add source form and the create response carries a `rowCapNotice`
- **THEN** the creator sees the `rowCapNotice` text verbatim as a warning that stays until dismissed
- **AND** the creator also sees that the source was created

#### Scenario: Google Sheets create over the cap shows the advisory
- **WHEN** a Google Sheets source is created from its Add source form and the create response carries a `rowCapNotice`
- **THEN** the creator sees the `rowCapNotice` text verbatim as a warning that stays until dismissed

#### Scenario: Google Sheets create finishing after the form was left still shows the advisory
- **WHEN** the creator leaves the Google Sheets form while a create is in flight, and the create response carries a
  `rowCapNotice`
- **THEN** the creator still sees the `rowCapNotice` text verbatim as a warning that stays until dismissed

#### Scenario: BigQuery create over the cap shows the advisory
- **WHEN** a BigQuery source is created from its Add source form and the create response carries a `rowCapNotice`
- **THEN** the creator sees the `rowCapNotice` text verbatim as a warning that stays until dismissed

#### Scenario: A create under the cap shows no advisory
- **WHEN** a Google Sheets, REST or BigQuery source is created and the create response carries no `rowCapNotice`
- **THEN** no advisory is shown, and only the existing created confirmation appears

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
