## ADDED Requirements

### Requirement: Writers that delete Outputs lock the pipeline row for update

A transaction that can delete an Output, a step or a root of a pipeline SHALL take the pipeline row `FOR UPDATE`, through a
privileged function, at step (3) of the verified order. A draft save SHALL choose this lock from the plan it made before
locking. When the plan made under the locks removes something and the earlier one did not, the save SHALL answer 409
`PATCH_SET_STALE` and write nothing. Writers that delete none of these SHALL keep `FOR NO KEY UPDATE`.

#### Scenario: A save that removes nothing does not wait for a run

- **WHEN** a run is writing a node's saved rows and a draft save that removes no step, Output or root is made
- **THEN** the save does not wait for the run's transaction at the pipeline row

#### Scenario: A delete waits for a run's write

- **WHEN** a run is writing a node's saved rows and a step, an Output, a root or a source of that pipeline is deleted
- **THEN** the delete waits for that transaction, and neither side fails with SQLSTATE `40P01`

## MODIFIED Requirements

### Requirement: G2 no deadlock with the system lock order
The save and every writer it requires to take the pipeline-row lock SHALL follow the VERIFIED order: `data_sources` rows
(source delete and teardown `FOR UPDATE`, root add `FOR KEY SHARE`), panels then dashboards (`lockForDeletion`, first and
once), the cycle advisory lock (only when an `upsertsource` ExistingSource edge is added or changed), the pipeline row
(`FOR UPDATE`, through `hel2272_lock_pipelines_for_delete`, for a transaction that can delete an Output, a step or a root;
`FOR NO KEY UPDATE`, through `hel1629_lock_pipelines`, for every other writer), alert rules by id, Outputs by (position, id).

#### Scenario: Concurrent mix
- **WHEN** a panel create, a pipeline delete, an Output delete, a source delete, a run's node-snapshot transaction and a
  save run concurrently, repeatedly
- **THEN** no transaction fails with SQLSTATE `40P01`
