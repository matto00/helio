## ADDED Requirements

### Requirement: Reading a source never loads its stored column list unless the list is used, and then within the shared budget
Every read of a stored source SHALL leave the source's stored column list out unless the caller uses the columns. This
covers ownership, existence, name, kind and configuration checks, row reads and writes, renames, deletes, tagged teardown,
startup migrations, scheduled and dataset-triggered runs including their joined, unioned and looked-up sources, source
sampling, and the data-source entries of the workspace context, workspace search and assistant tools. Such a read SHALL
succeed whatever the list's width.

A caller that uses the columns SHALL receive the same entries as before (name, canonical type, nullability, with the same
warning for an unrecognised stored type), read without holding the stored document or a parsed copy of it in memory. When
the lists of one step are together larger than the ordinary size (20,000 columns and 640,000 name characters), the step
SHALL first claim one estimate covering all of them from the per-instance source rows pool, computed from stored counts,
as its last waiting acquisition, and SHALL release it exactly once on every outcome: when the response's bytes are
written for an analysis whose lists go into its response, when the step ends otherwise. Such an analysis (full and batched
analyze, node capabilities, analyzing a proposal) SHALL write its response from the claimed lists without holding a JSON
copy, a text copy or a byte copy of any list, and SHALL charge the lists its steps derive before it answers; the body SHALL be
byte-identical to before, the columns added, removed or retyped since the last run included. The stored drift baseline SHALL be
compared without being read into memory. A charge that could not fit even if the request were alone, because of what the
request itself already holds, SHALL be refused as too wide, never as busy. A list that is only checked SHALL give its claim back when that check ends, so several checks in
one request do not add up. A step of ordinary size SHALL take no claim, so it is never
refused because the pool is full. An estimate larger than the pool's whole capacity SHALL be
refused with the fixed too-wide refusal (422) and a claim that does not fit with the pool's busy refusal (503), before any
list is read. This covers analyzing a pipeline (full and concise), node capabilities, expression validation, analyzing a
proposal, the column check of an Output at a saved node, the secondary-source schemas of a create or dry run, the previous
list a file refresh or a config edit answers with, and a patch-set
data-source edit's prior state. The batched analyze (`context-analyze`) SHALL NOT fail for width or a full pool: it SHALL
omit the pipelines whose lists do not fit, which a client then analyzes one by one.

A refresh or a config edit SHALL answer with the same column list as before. When it needs a claim for that list before
anything is saved, a refusal SHALL save nothing. When a config edit was saved, its re-read failed, and the previous list is
too large to be claimed at that moment, the answer SHALL be 503 with a message that says the edit was saved.

A patch-set data-source edit's charge SHALL also cover the JSON copy of the list its result carries and SHALL be held until
the patch-set request's response is marshalled, for a preview, an apply and an undo alike. When no other edit of the set reads
that source's columns, the parsed list SHALL be dropped once the copy is built and only the copy's own cost SHALL stay charged.

A patch-set apply or undo refused for a column list SHALL change nothing: every list a later write of the request needs
SHALL be claimed before its first write, an undo's for all of its data-source restores before anything is restored. A patch set
SHALL be judged whole before its first write, the claims its inline SQL and REST roots take included: what the request keeps to
its end plus the most it holds for one step only SHALL fit the pool, or the set SHALL be refused as too wide (422). That verdict
SHALL NOT depend on the order of the edits, and a preview SHALL refuse what the apply would refuse.

#### Scenario: A wide rename beside a pipeline create over an inline SQL root
- **WHEN** a patch set renames a source with about 657,000 stored columns and creates a pipeline over an inline SQL root, with no
  other edit reading the renamed source, in either order, on an otherwise empty pool
- **THEN** its preview and its apply succeed

#### Scenario: A set with an inline root that cannot fit
- **WHEN** a patch set's kept lists leave no room for the claim an inline SQL or REST root takes
- **THEN** preview and apply answer 422 too wide in every order of the edits, and nothing is written

#### Scenario: An undo of several edits on a full pool
- **WHEN** a patch set that renamed a wide source and created an Output is undone while the pool has no room
- **THEN** it answers the busy 503, the Output and the new name are both still there, and the same undo later restores both

#### Scenario: An apply that could not hold a later create's list
- **WHEN** a patch set deletes a pipeline, creates a pipeline with Outputs over a wide source, and renames another wide
  source whose lists together do not fit the pool
- **THEN** it is refused too wide, and the pipeline it would have deleted is still there

#### Scenario: A full pool does not refuse an ordinary analyze
- **WHEN** a pipeline over sources with ordinary column lists is analyzed while the rows pool has no free capacity
- **THEN** it answers 200 with the same body as before and takes no claim

#### Scenario: A wide analyze claims before it reads
- **WHEN** a pipeline over a source with a very wide stored list is analyzed while its estimate does not fit the pool
- **THEN** it is refused busy with 503 before any list is read, and the pool's free capacity is unchanged afterwards

#### Scenario: A Sleeper-sized analyze on an empty pool
- **WHEN** a pipeline over a source with about 657,000 stored columns is analyzed on an otherwise empty pool
- **THEN** it answers 200 with the same body as before and no whole stored document is parsed

#### Scenario: Several wide analyzes at once
- **WHEN** three analyzes of a pipeline with five steps over a source with about 657,000 stored columns run at the same
  time
- **THEN** the backend does not run out of memory, at least one answers 200, and each other answers 200 or the busy 503

#### Scenario: A patch set adds several Outputs to a wide pipeline
- **WHEN** a patch set creates three Outputs at steps of one pipeline over a source with about 657,000 stored columns, on
  an otherwise empty pool
- **THEN** its preview and its apply succeed as before

#### Scenario: A Sleeper-sized source that changed since the last run
- **WHEN** a pipeline with two column-deriving steps is analyzed on an otherwise empty pool over a source with about 657,000
  stored columns that differs from the baseline of its last run
- **THEN** it answers 200 with the same drift and body as before

#### Scenario: A patch set edits a wide source and adds an Output over it
- **WHEN** a patch set renames a source with about 657,000 stored columns and creates an Output at a step over it, in either
  order, on an otherwise empty pool
- **THEN** its preview and its apply succeed as before

#### Scenario: A patch set edits two wide sources
- **WHEN** a patch set renames two sources whose charges together exceed the pool's whole capacity
- **THEN** it is refused with the too-wide refusal, not the busy one, and nothing is changed

#### Scenario: A file source is refreshed
- **WHEN** a CSV, text, PDF or image source is refreshed
- **THEN** the response carries the same column list as it did before this change, never an empty one

#### Scenario: A wide source is only checked
- **WHEN** a request only needs a wide source to exist, belong to the caller, or be of a kind (a row write, a delete, a
  pipeline edit, a first-run build, a scheduled run's join)
- **THEN** its stored column list is not read and no claim is taken for it

#### Scenario: A patch-set rename of a wide source
- **WHEN** a patch set renames a source with a very wide stored list
- **THEN** preview and apply return the same states and the same fingerprint as before, the list is read once under a
  charge, and the apply does not read it again

### Requirement: The sources list streams wide column lists in bounded batches
`GET /api/data-sources` and the response of a rename SHALL carry each source's column list exactly as before, byte for
byte. When the page's lists are together of ordinary size, it SHALL be answered as an ordinary response with a content
length, take no claim, and use a number of database statements that does not depend on the number of sources; each
source SHALL be paired with the list of the same version of its row. Otherwise the lists beyond the ordinary size SHALL be
streamed in batches of a fixed maximum of columns and name characters, one batch in memory at a time, so the memory of a
page does not grow with the number or the width of its sources. What such a page holds at once SHALL be charged once,
before the response starts, and held until the response ends; no page SHALL be refused as too wide. A source that is
changed, widened or deleted before its last batch was read SHALL end the response as failed, never deliver a mixed or an
empty list. A list of more than 20,000 columns SHALL NOT be scanned before the response starts; an entry of it that does not
map (only a write outside the application can make one) SHALL end the response as failed. A rename whose answer needs a claim
SHALL take it before the name is saved, so that a refusal SHALL save nothing.

#### Scenario: Several Sleeper-sized sources
- **WHEN** the caller lists a page holding three sources of about 657,000 columns each
- **THEN** the response is complete and byte-identical to before, and at no time does the request hold more than the
  ordinary lists and one batch of columns

#### Scenario: An ordinary page on a full pool
- **WHEN** the caller lists 200 sources of 100 columns each while the rows pool has no free capacity
- **THEN** the response is 200, byte-identical to before, has a content length, and uses the same number of statements as
  a page of two sources

#### Scenario: A wide page on a full pool
- **WHEN** a page needs a charge and the pool has no room within the request's wait
- **THEN** it answers 503 with the busy refusal before any body byte is sent

#### Scenario: A source refreshed or deleted mid-stream
- **WHEN** a wide source is rewritten or deleted after the first of its batches was sent
- **THEN** the response fails instead of completing

#### Scenario: The caller goes away
- **WHEN** the client disconnects while a wide page is being streamed
- **THEN** no further batch is read and the charge returns to the pool

## MODIFIED Requirements

### Requirement: Pipeline creation and apply read a root's stored column list only under a claim, without a full parse
Creating a pipeline (`POST /api/pipelines`, and every proposal, combined-proposal, patch-set, assistant or first-run
apply that creates one), validating or applying a pipeline proposal, and previewing or applying a patch-set pipeline
edit, SHALL check that a root named by an existing source id exists and belongs to the caller without reading that
source's stored column list. Analyzing a proposal (`analyze-proposal`, before any apply) is covered by the requirement on
reading a stored source. A step that needs no column list (a dry run or creation with no Outputs, whether or not it has steps)
SHALL read none and take no claim for one.

A step that needs a root's column list (a dry run, or a creation, with Outputs) SHALL use the column list the
same request wrote for that root when the request created the root itself, and SHALL NOT read it back from storage. For
every other root it SHALL read the stored column list at most once per step, building only the column entries (name,
type, nullability) without holding the stored document or a parsed copy of it in memory, and, unless the
step's lists are together of ordinary size (at most 20,000 columns and 640,000 name characters), only after claiming, from
the per-instance source rows pool, one estimate covering every stored list that step reads, those of joined, unioned and
looked-up sources included, computed from stored column
counts and column-name characters without reading any column list into memory. The column entries SHALL equal those
today's read produces, including the canonical type and its warning for an unrecognised stored type.

A step of ordinary size SHALL take no claim and SHALL NOT be refused because the pool is full. That claim SHALL be a single acquisition per step, taken after the step's other waiting acquisitions, so the request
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

#### Scenario: An ordinary root on a full pool
- **WHEN** a pipeline with Outputs is created over an existing source with an ordinary column list while the pool has no
  free capacity
- **THEN** no claim is taken for the list and the pipeline is created
