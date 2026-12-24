## ADDED Requirements

### Requirement: A pipeline whose column lists do not fit is omitted, not failed
The read SHALL claim the column lists of the pipelines it answers within the shared rows budget, at most half of it. It
SHALL omit the item of a pipeline whose lists do not fit that share, or do not fit the budget's free capacity at that
moment, log one warning naming the pipeline, and answer `200` with the others. Pipelines whose lists are together of
ordinary size (20,000 columns and 640,000 name characters) SHALL never be omitted for this reason. Pipelines that read the
same source SHALL count its list once.

#### Scenario: Several pipelines over one very wide source
- **WHEN** the caller owns five pipelines whose steps keep the columns of one source with about 657,000 stored columns, and
  the budget is free
- **THEN** all five items are present and equal their per-pipeline analyze

#### Scenario: The budget is full
- **WHEN** the caller owns ordinary pipelines and one over a very wide source while the shared budget has no free capacity
- **THEN** the response is `200`, the ordinary pipelines' items are present, and the wide one's is omitted
