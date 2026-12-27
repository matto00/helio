## MODIFIED Requirements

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

