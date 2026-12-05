## MODIFIED Requirements

### Requirement: An opt-in body is bounded by its JSON value count

When a REST source's effective body limit exceeds the server default, each 2xx body SHALL be checked, before it is
parsed, against a fixed budget of JSON values, using a scan that does not build the parsed document. A body over the
budget SHALL fail the read with an error naming the source and saying the response holds too many JSON values; rows SHALL
NOT be silently dropped. The budget SHALL be a code constant chosen from a recorded heap measurement so every opt-in
worst case stays within the opt-in share of the production heap measured for it. Reads at the default body limit are
bounded by their own requirement below, not by this value budget.

#### Scenario: A dense opt-in body is refused loudly
- **WHEN** a source with a raised `maxResponseBytes` receives a body holding more JSON values than the budget
- **THEN** the read fails naming the source and the value budget, and no rows are produced

#### Scenario: A realistic large document passes
- **WHEN** a source with `maxResponseBytes` at the ceiling receives a ~14.6 MB document of ~11,000 objects
- **THEN** the read succeeds

#### Scenario: Default-limit reads are not scanned
- **WHEN** a source with no `maxResponseBytes` receives a body under 8 MiB holding more JSON values than the opt-in budget
- **THEN** the body is not scanned against the opt-in value budget and is not refused by it (it is bounded only by the default-limit heap estimate below; the title is kept because openspec refuses to drop or rename an existing scenario in a MODIFIED block)

### Requirement: Concurrent large reads are bounded per instance

A REST read whose effective body limit exceeds the server default SHALL hold one of a fixed number of per-instance
large-read permits from before its first request until its rows have been produced or it has failed, across every page
and retry of that read (one permit per read). The permit count SHALL be derived from the recorded
heap measurement so that the permits' worst cases together fit within the share of the production heap measured for
them. A read that cannot obtain a permit within a bounded wait SHALL fail with an error saying the server is busy with
other large reads; it SHALL NOT proceed without a permit. Reads at the default body limit SHALL NOT take a permit.

#### Scenario: Reads beyond the permit count wait, then fail loudly
- **WHEN** more large reads than there are permits are started at once on one instance and none finishes within the
  bounded wait
- **THEN** each read without a permit fails with the busy error, and no more than the permit count are ever reading at
  once

#### Scenario: Default-limit reads are unaffected
- **WHEN** every large-read permit is held
- **THEN** a REST read with no `maxResponseBytes` does not wait for a permit

## ADDED Requirements

### Requirement: A default-limit body is bounded by its estimated parse heap

Each 2xx body of a REST read at the default body limit SHALL be scanned, before it is decoded or parsed, by a scan
that does not build the parsed document, and its parse heap SHALL be estimated from the scan's counts and the body size
using coefficients fitted as an upper bound over recorded measurements. A body whose estimate exceeds the per-read
budget (25% of the production heap, 384 MB for the 2 GiB container) SHALL fail the read before parsing with an error
naming the source and saying the response is too dense to read safely; rows SHALL NOT be silently dropped. The budget
SHALL be chosen so that no realistic default-limit body that parses today is refused; the shapes measured SHALL be
recorded.

#### Scenario: A body denser than the budget is refused loudly
- **WHEN** a REST source with no `maxResponseBytes` receives a body whose estimated parse heap exceeds the per-read budget
- **THEN** the read fails before parsing, naming the source and saying the response is too dense, and no rows are produced

#### Scenario: Realistic default-limit bodies still read
- **WHEN** a REST source with no `maxResponseBytes` receives an 8 MiB paged list page, nested objects, wide rows, a
  time-series array, or a large body of long text records
- **THEN** the read succeeds exactly as before this capability

#### Scenario: The densest measured 8 MiB body still reads
- **WHEN** a REST source with no `maxResponseBytes` receives an 8 MiB array of one-digit numbers
- **THEN** the read succeeds, because its measured parse heap is under the per-read budget

### Requirement: Concurrent default-limit reads are bounded per instance

REST reads at the default body limit SHALL reserve each request's body from a per-instance body pool (256 MB) before
the request is issued, weighted by the body limit and reduced to the response's declared length once one is known; and
SHALL draw each 2xx body's estimated parse heap from a per-instance parse pool (384 MB). No pool wait SHALL occur while
a received response body is held unread. Both pools are separate from the large-read permits, so the transient heap of
all concurrent default-limit reads on one instance is bounded by the two pools' capacities together (640 MB). A read
SHALL hold at most one page's reservations at a time and SHALL release them before it issues its next request and when
the work they cover (buffering, parsing, extracting rows) ends, whatever its outcome. When a read is abandoned while
such work is still running, the reservation SHALL stay held until that work ends and SHALL then be released; an
abandoned read SHALL take no new reservation. A reservation that fits the free capacity SHALL be granted at once, even while a larger
reservation waits. A reservation that does not fit SHALL wait a bounded time and then fail the read with the existing
busy error. Opt-in reads SHALL NOT draw from either pool.

Before it reserves from the body pool, each default-limit request SHALL take one of a fixed number (4) of per-principal
slots, where the principal is the owner of the connector the source reads through or, for a bare-URL read, the calling
user. A principal with every slot in use SHALL wait without holding pool capacity and then fail with an error saying
too many REST source reads are running at once for the account that owns the source's connector and to try again once
its other reads finish, so one principal's slow upstream cannot occupy more than its slots' share of the body pool.
Every page and retry of a read takes a slot. No slot SHALL outlive the read that took it, including a read abandoned
while waiting for a slot.

This cap introduces two failures for reads that succeed without it, accepted by the owner: (1) when one owner already
has 4 default-limit requests in flight, a 5th waits a bounded time and fails with the per-account busy error if none of
the 4 finishes within that wait (a run fails when any of its roots fails); (2) a paged read's waits for a slot count
against its 120 s total paging time budget, so paged reads squeezed 4 at a time can exceed it and fail with
"Pagination exceeded its 120 s total time budget after N completed pages". A slot wait SHALL NOT outlast the paging
time budget.

Every read-limit error (the too-dense refusal, the per-account and instance busy errors, the opt-in value budget and
the paging time budget) SHALL reach the user of a run, preview or sample naming the source, including when it occurs on
the second or a later page of a paged read; it SHALL NOT be replaced by a generic failure message.

#### Scenario: A fifth concurrent read of one owner waits, then fails, while another owner proceeds
- **WHEN** one owner has 4 default-limit requests in flight to upstreams that do not answer, and starts a fifth, while a
  different owner starts a read
- **THEN** the other owner's read proceeds immediately, and the fifth read waits and then fails with the per-account
  busy error without taking body-pool capacity

#### Scenario: More roots than the cap against fast upstreams still succeed
- **WHEN** a run of one owner reads 8 default-limit REST roots whose upstreams answer promptly
- **THEN** the run succeeds, the slots being reused as requests finish

#### Scenario: Slot waits past the paging time budget end as a paging time-out
- **WHEN** a paged read's wait for a slot reaches its total paging time budget
- **THEN** the read fails with the paging time-budget error and issues no further request

#### Scenario: A limit error on a later page reaches the run
- **WHEN** a paged default-limit root's second page is refused by the per-account cap or as too dense
- **THEN** the run's error names the source, the page and the limit message, not a generic pipeline failure

#### Scenario: One tenant's slow upstream does not block another tenant
- **WHEN** one principal has all of its slots held by requests to an upstream that has not yet answered
- **THEN** a default-limit read of another principal proceeds immediately, and the first principal's next read waits
  without taking body-pool capacity

#### Scenario: Small reads are not held up by a dense read
- **WHEN** the pool is nearly full and a dense read is waiting for capacity
- **THEN** a small default-limit read whose estimate fits the free capacity proceeds immediately

#### Scenario: The pool's capacity is never exceeded
- **WHEN** many default-limit reads are started at once on one instance
- **THEN** the sum of their granted reservations never exceeds the pool's capacity, and a read that cannot be granted
  within the bounded wait fails with the busy error

#### Scenario: An abandoned read returns its capacity
- **WHEN** a paged default-limit read hits its total time budget while a page is still being read or is waiting for capacity
- **THEN** the read fails, and once its in-flight work ends both pools are back at their full capacity

#### Scenario: Opt-in and default reads are bounded independently
- **WHEN** the large-read permit is held by an opt-in read
- **THEN** a default-limit read still proceeds when its estimate fits the default-read pool

### Requirement: The production container memory matches the heap the limits assume

Every path that deploys the backend SHALL set the same container memory, and it SHALL be the memory the read budgets
were sized against (2 GiB, a 1,536 MB heap at 75%). A check run in CI SHALL fail when a deploy path omits the setting
or the paths disagree.

#### Scenario: A deploy path drops the memory setting
- **WHEN** the CD workflow's deploy flags carry no `--memory`
- **THEN** the CI check fails naming the workflow

#### Scenario: The deploy paths disagree
- **WHEN** the CD workflow and the manual deploy script set different container memory
- **THEN** the CI check fails naming both values
