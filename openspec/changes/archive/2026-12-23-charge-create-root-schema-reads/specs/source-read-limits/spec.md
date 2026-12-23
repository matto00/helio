## ADDED Requirements

### Requirement: Pipeline creation and apply read a root's stored column list only under a claim, without a full parse
Creating a pipeline (`POST /api/pipelines`, and every proposal, combined-proposal, patch-set, assistant or first-run
apply that creates one), validating or applying a pipeline proposal, and previewing or applying a patch-set pipeline
edit, SHALL check that a root named by an existing source id exists and belongs to the caller without reading that
source's stored column list. Analyzing a proposal (`analyze-proposal`, before any apply) is not covered by this
requirement. A step that needs no column list (a dry run or creation with no Outputs, whether or not it has steps)
SHALL read none and take no claim for one.

A step that needs a root's column list (a dry run, or a creation, with Outputs) SHALL use the column list the
same request wrote for that root when the request created the root itself, and SHALL NOT read it back from storage. For
every other root it SHALL read the stored column list at most once per step, building only the column entries (name,
type, nullability) without holding the stored document or a parsed copy of it in memory, and only after claiming, from
the per-instance source rows pool, one estimate covering every stored list that step reads, computed from stored column
counts and column-name characters without reading any column list into memory. The column entries SHALL equal those
today's read produces, including the canonical type and its warning for an unrecognised stored type.

That claim SHALL be a single acquisition per step, taken after the step's other waiting acquisitions, so the request
never holds it while waiting for another. It SHALL NOT wait once the request holds pool capacity, and otherwise SHALL wait
as a SQL read's claim does today. It SHALL be released exactly once on every outcome: a dry run's when the dry run ends
and before anything is written, a creation's when the creation completes. An estimate larger than the pool's whole
capacity SHALL refuse with the fixed too-wide refusal, and a claim that does not fit with the pool's busy refusal,
before any list is read, each reported the way that route already reports a root's read-limit refusal and naming no
field; no pipeline, step, Output or inline source SHALL be left behind.

Every creation, validation, preview or apply whose claims fit SHALL produce exactly the pipeline, steps, Outputs, sources
and response it produces today. Adding a root to an existing pipeline SHALL behave as today. A read that finds more
columns or column-name characters than its claim was sized for SHALL stop and refuse busy.

#### Scenario: A simple create over a wide root
- **WHEN** a pipeline with no steps or Outputs is created over an existing source with a very wide stored column list
- **THEN** no column list is read, no rows-pool claim is taken for it, and the pipeline is created as before

#### Scenario: A create with steps but no Outputs over a wide root
- **WHEN** a pipeline with steps and no Outputs is created over an existing source with a very wide stored column list
- **THEN** no column list is read, no rows-pool claim is taken for it, and the pipeline and its steps are created as
  before

#### Scenario: A create with Outputs over a wide existing root
- **WHEN** a pipeline with Outputs is created over an existing source with a very wide stored column list
- **THEN** that column list is read once, after its estimate was claimed from the rows pool, and the pool is back to the
  capacity it had before once the creation ends

#### Scenario: A Sleeper-sized existing root on an empty pool
- **WHEN** a proposal with Outputs is applied over an existing source whose stored column list has about 657,000 columns,
  on an otherwise empty pool
- **THEN** the apply succeeds and its response is the same as before

#### Scenario: The pool is full at create
- **WHEN** a create that needs an existing root's column list runs while its estimate does not fit the free pool and the
  request already holds pool capacity
- **THEN** it is refused busy at once, the column list is never read, and nothing is left behind

#### Scenario: A proposal apply over an existing wide root
- **WHEN** a proposal with Outputs is applied over an existing source with a very wide stored column list
- **THEN** the resolve step reads no column list, the dry run and the creation each read it once under a claim, the dry
  run's claim is released before anything is written, and the apply's response is the same as before

#### Scenario: A patch-set pipeline creation over an existing wide root
- **WHEN** a patch-set that creates a pipeline with Outputs over an existing wide root is previewed or applied
- **THEN** its ownership check reads no column list, and each column-list read is taken under a claim as above

#### Scenario: An apply that created its own wide root
- **WHEN** a proposal apply creates a wide REST root and then creates the pipeline with Outputs over it
- **THEN** the pipeline creation uses the column list the apply wrote, reads nothing back, takes no second claim for that
  root, and the apply's response is the same as before

#### Scenario: An inline SQL root and a wide existing root on a busy pool
- **WHEN** a create with Outputs names an inline SQL root and a wide existing root while the pool has no room
- **THEN** the request never holds the existing root's claim while waiting for the SQL root's, it gets one refusal, and
  nothing is left behind

#### Scenario: Two existing wide roots that do not fit together
- **WHEN** a create with Outputs names two existing wide roots whose summed estimate exceeds the pool's whole capacity
- **THEN** it is refused with the too-wide refusal before either column list is read

#### Scenario: A stored unrecognised type
- **WHEN** an existing root's stored column list carries a type that is not canonical
- **THEN** the column is read as `string` and the same warning is logged as today

#### Scenario: A root the caller does not own
- **WHEN** a create, proposal validation or apply, or a patch-set names a source id the caller does not own or that
  does not exist
- **THEN** it is refused not found exactly as before, and no column list is read
