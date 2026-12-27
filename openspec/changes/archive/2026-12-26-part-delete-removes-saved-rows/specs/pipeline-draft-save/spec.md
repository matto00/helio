## ADDED Requirements

### Requirement: Undo of a draft save does not restore saved rows

An Undo that recreates a step or an Output SHALL NOT bring back the saved rows the save deleted, and SHALL NOT start a refill.
The restored Output's rows endpoint SHALL answer `materialized: false` until a run succeeds after the Undo. The pipeline editor SHALL
say that there is no saved data yet, never show the old rows and never show an empty result as if the run had returned none.
It SHALL NOT compare the restored Output with a run whose history the save deleted, and while it says there is no saved data it
SHALL NOT also say that it shows the last run.

One window is accepted and not covered by the sentences above: an Undo while a run is going. If that run skips the node (no
Output was on it when it wrote) and then succeeds after the Undo, the restored Output answers `materialized: true` with no
rows, and the editor shows an empty result, until the next run. No old rows are shown.

#### Scenario: Undo of a save that removed an Output

- **WHEN** a draft save removed the only Output of a node, and the user undoes it
- **THEN** the Output is back under its id, its rows endpoint answers no items and `materialized: false`
- **AND** after a run that started after the Undo succeeds, it returns that run's rows

#### Scenario: The editor after the Undo

- **WHEN** the live column must show the restored Output from saved data
- **THEN** it says "No saved data yet. Save & run to populate it."
- **AND** it shows no caption or marker that says the column shows the last run

#### Scenario: The last-run comparison after the Undo

- **WHEN** the editor had read the Output's history before the save, and the user undoes the save
- **THEN** the history is read again and the restored Output shows no difference against a last run
- **AND** an Output the save did not touch still shows its difference
