## MODIFIED Requirements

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
too many REST or BigQuery source reads are running at once for the account that owns the source's connector and to try again once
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
