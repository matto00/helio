## MODIFIED Requirements

### Requirement: The production container memory matches the heap the limits assume

Every path that deploys the backend SHALL set the same container memory, and it SHALL give the heap the read budgets
were sized against (3 GiB, a 1,536 MB heap at 50%). A check run in CI SHALL fail when a deploy path omits the setting,
when the paths disagree, or when the container memory times the image's heap percentage is not 1,536 MB.

#### Scenario: A deploy path drops the memory setting
- **WHEN** the CD workflow's deploy flags carry no `--memory`
- **THEN** the CI check fails naming the workflow

#### Scenario: The deploy paths disagree
- **WHEN** the CD workflow and the manual deploy script set different container memory
- **THEN** the CI check fails naming both values

#### Scenario: The heap percentage and the memory drift apart
- **WHEN** the container memory or the image's heap percentage changes without the other
- **THEN** the CI check fails naming the resulting heap

### Requirement: A default-limit body is bounded by its estimated parse heap

Each 2xx body of a REST read at the default body limit SHALL be scanned, before it is decoded or parsed, by a scan
that does not build the parsed document, and its parse heap SHALL be estimated from the scan's counts and the body size
using coefficients fitted as an upper bound over recorded measurements. A body whose estimate exceeds the per-read
budget (25% of the production heap, 384 MB of the 1,536 MB heap) SHALL fail the read before parsing with an error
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
