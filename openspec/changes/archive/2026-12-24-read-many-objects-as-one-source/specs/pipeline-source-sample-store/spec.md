## MODIFIED Requirements

### Requirement: Sample label rules

Each sampleable root source shown on the pipeline page, in both the desktop spine layout and the phone layout, SHALL
carry a label and a refresh control with these rules (a root source that is not sampleable for the caller SHALL carry
neither): a non-static source (any source read from outside on each sample, such as `rest_api`, `sql`, `gcs`, `s3`,
or a URL-backed file source) SHALL always show "sample · N rows · fetched <age>" when exact or "sample · first R of
N rows · fetched <age>" when truncated, where R is the number of rows the sample holds (1,000 for a full sample); any
source with more than 1,000 rows, static included, SHALL show "first 1,000 of N rows" plus the caveat that counts and
aggregates describe the sample; only a static source with an exact sample SHALL show "Static · N rows". When a truncated
live read has no known total, N SHALL read R followed by "+" ("1,000+" for a full sample).

#### Scenario: Non-static exact sample
- **WHEN** a REST source's sample has 412 rows and is not truncated
- **THEN** the label reads "sample · 412 rows · fetched <age>" and shows no caveat

#### Scenario: Non-static prefix sample
- **WHEN** a SQL source's sample is truncated with a known total of 12,431
- **THEN** the label reads "sample · first 1,000 of 12,431 rows · fetched <age>" with the caveat

#### Scenario: A truncated sample holding fewer than 1,000 rows
- **WHEN** an `s3` prefix source left objects out and its sample holds 200 rows with no known total
- **THEN** the label reads "sample · first 200 of 200+ rows · fetched <age>" with the caveat

#### Scenario: A row cap below the sample size
- **WHEN** a REST source with `rowCap: 500` is sampled and the reply holds 3,303 rows
- **THEN** the label reads "sample · first 500 of 3,303 rows · fetched <age>" with the caveat

#### Scenario: Static source over the cap
- **WHEN** an uploaded CSV has 12,431 rows
- **THEN** the label reads "first 1,000 of 12,431 rows" with the caveat and no capture age

#### Scenario: Static exact sample
- **WHEN** a dataset source has 30 rows
- **THEN** the label reads "Static · 30 rows"

#### Scenario: Viewer's card
- **WHEN** a viewer grantee views a shared pipeline whose root source they do not own
- **THEN** that source's card shows no sample label and no refresh control
