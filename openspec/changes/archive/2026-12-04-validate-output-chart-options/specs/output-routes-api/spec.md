## ADDED Requirements

### Requirement: Output config writes validate chartOptions keys and value types

Every Output config write (create on `POST /api/pipelines/:id/outputs`, `PATCH /api/outputs/:id`, the Outputs of a
single-call `POST /api/pipelines`, a patch-set / proposal output create or update, and a pipeline draft save) SHALL
judge `config.chartOptions` against this accepted shape, and reject any violation with a 400 whose message names the key
path starting at `chartOptions`:

- `chartOptions` is an object or `null`; each of its entries is one of `line`, `bar`, `pie`, `scatter`, `histogram`,
  whose value is an object or `null`.
- `line`: `smooth`, `showPoints`, `areaFill`, each a boolean.
- `bar`: `orientation` one of `vertical`, `horizontal`; `stacking` one of `none`, `stacked`, `normalized`; `barGapPct`
  a number from 0 to 100.
- `pie`: `donutHolePct` a number from 0 to 90; `showPercentLabels` a boolean.
- `scatter`: `sizeField`, `colorField`, each a string.
- `histogram`: `binCount` a whole number from 2 to 100.
- Every known entry or option value may also be `null` (treated as absent). A `null` for an unknown entry or option is
  accepted only when that path is stored (it clears it); otherwise it is rejected like any unknown key.

The message SHALL start `Invalid chartOptions:`, SHALL name paths only from this vocabulary, SHALL name an unknown key
only when that key is a short plain identifier (otherwise a fixed placeholder stands in for it), SHALL suggest a known
key of the same entry that shares a 5-character prefix with (or is within edit distance 2 of) an unknown key, SHALL
list at most 10 problems, and SHALL never contain a value from the request.

Only what a write introduces or changes is judged: a `chartOptions` path whose written value equals the value stored at
the same path is accepted unjudged. Three restore paths that write back previously stored config, and that no request
body reaches, are never judged: patch-set rollback, pipeline draft-save undo, and patch-set undo of bound Outputs.

#### Scenario: A near-miss key gets a suggestion

- **WHEN** a chart Output is written with `chartOptions: {"bar": {"stacked": true}}`
- **THEN** the 400 message names `chartOptions.bar.stacked` and suggests `stacking`

#### Scenario: binCount violations use the same message shape

- **WHEN** a chart Output is written with `chartOptions.histogram.binCount` of 101
- **THEN** the 400 message names `chartOptions.histogram.binCount` and its range 2 to 100

#### Scenario: Null for an unknown key

- **WHEN** a fresh chart Output is written with `chartOptions: {"bar": {"stacked": null}}` or `{"area": null}`
- **THEN** the response is 400 naming that path
- **WHEN** an Output storing `chartOptions.bar.stacked: true` is PATCHed with `chartOptions: {"bar": {"stacked": null}}`
- **THEN** the write succeeds

#### Scenario: An unknown option key is rejected naming its path

- **WHEN** a chart Output is created or updated with `chartOptions: {"bar": {"stacked": true}}`
- **THEN** the response is 400, the message names `chartOptions.bar.stacked`, and nothing is written

#### Scenario: An unknown chart-type entry is rejected

- **WHEN** a chart Output is written with `chartOptions: {"area": {}}`
- **THEN** the response is 400 naming `chartOptions.area`

#### Scenario: A wrongly typed or out-of-range value is rejected without echoing it

- **WHEN** a chart Output is written with `chartOptions.bar.stacking` of `"stack"`, `chartOptions.line.smooth` of
  `"yes"`, or `chartOptions.pie.donutHolePct` of 95
- **THEN** the response is 400 naming that path and its accepted values or range, and the message does not contain the
  written value

#### Scenario: Every option the product reads is accepted

- **WHEN** a chart Output is written with every option key above set to a valid value, or with any of them `null`
- **THEN** the write succeeds and the config is stored as sent

#### Scenario: Every write path validates the same way

- **WHEN** the same invalid `chartOptions` is sent through each Output config write path listed above
- **THEN** each rejects it naming the same key path and writes nothing: a 400 on every path except a patch-set output update edit, which keeps the patch-set contract for edit failures (200 with `edits: []` and a `failure` naming the path)

#### Scenario: A stored Output holding an unknown key keeps working

- **GIVEN** a chart Output whose stored config holds `chartOptions: {"bar": {"stacked": true, "stacking": "stacked"}}`
  written directly to the database
- **WHEN** it is read (`GET /api/outputs/:id`, its rows, a dashboard panel placing it) or a PATCH changes only a
  non-`chartOptions` key
- **THEN** each succeeds, and the stored `chartOptions` is returned and rendered unchanged

#### Scenario: A PATCH touching chartOptions on such an Output judges only what it changes

- **GIVEN** the same stored Output
- **WHEN** a PATCH re-sends `chartOptions` with `bar.stacked: true` unchanged and `bar.stacking` changed to
  `"normalized"`
- **THEN** the write succeeds
- **WHEN** a PATCH sends `chartOptions` with `bar.stacked` changed to `false`
- **THEN** the response is 400 naming `chartOptions.bar.stacked`
- **WHEN** a PATCH sends `chartOptions` without `bar.stacked`
- **THEN** the write succeeds and the stored `chartOptions` no longer holds it
