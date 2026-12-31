## ADDED Requirements

### Requirement: Every row is added while a key column has never had a value
A key column SHALL count as having had a value once a row that was stored when the key's columns were last set, or one received since, held a value in it (a value being what the key
compares: null and missing are none, empty text is one). It SHALL keep counting so until other columns are set, also after those rows were dropped or replaced. While a key column has not had one, a
source SHALL store every row it receives, whichever row it keeps, and take none out, repeats inside one delivery included. From the delivery that brings the last missing value on, rows SHALL be
replaced or left out as described above; rows stored before SHALL NOT be changed by that. This SHALL be decided together with the write, so that deliveries written at the same moment, on one or two server
instances, give the result of one after the other.

#### Scenario: One of two names is mistyped
- **WHEN** a source keyed by `shpo` and `order` that keeps the newest holds order 17 of shop A, and order 17 of shop B arrives
- **THEN** both rows are stored and no row is counted as replaced

#### Scenario: One of two names is mistyped, keeping the first row
- **WHEN** the same source keeps the first row and order 17 of shop B arrives
- **THEN** both rows are stored and no row is counted as left out

#### Scenario: Every column has had a value
- **WHEN** a source keyed by `shop` and `order` that keeps the newest holds order 17 of shop A, and order 17 of shop A arrives again
- **THEN** the new row replaces the stored one

#### Scenario: A column that is sometimes empty
- **WHEN** a source keyed by `shop` and `order` has received a row with a shop, holds order 17 without one, and order 17 without a shop arrives
- **THEN** the new row replaces the stored one, also when every row with a shop has been dropped since

#### Scenario: The first value arrives
- **WHEN** a source keyed by `shop` and `order` that keeps the newest holds order 17 twice without a shop, and order 17 of shop A arrives
- **THEN** it holds three rows, and from then on rows are replaced

#### Scenario: Two first values at once
- **WHEN** two deliveries, one with the first value of one key column and one with that of the other, are written at the same moment by two server instances
- **THEN** both columns count as having had a value afterwards

### Requirement: Page and API name a key column that has never had a value
While a source with a key holds rows and a key column has never had a value, the source page SHALL name the column and say what happens to new rows until it has one, and the token status answer SHALL list it in
`dedupe.keyColumnsWithoutValue`, in the key's order. Otherwise the field SHALL be absent and the page SHALL say nothing of it. While it is so, the page SHALL say that a repeated delivery is added twice.

#### Scenario: A mistyped name among several
- **WHEN** a source keyed by `shpo` and `order` receives rows with `shop` and `order`
- **THEN** the page names `shpo` and the answer lists only `shpo`, also after the page is loaded again

#### Scenario: The name was corrected
- **WHEN** the key is changed from `shpo` to `shop` and the status cannot be read again
- **THEN** the page no longer names `shpo`

#### Scenario: Keep the first row
- **WHEN** the same source keeps the first row
- **THEN** the page names `shpo` and says that every new row is added until it has a value

#### Scenario: No rows yet
- **WHEN** a source with a key has received nothing
- **THEN** no column is named

## MODIFIED Requirements

### Requirement: A row key decides what happens to a row that is already stored
A webhook source in `incremental` mode MAY have a row key: 1 to 10 different column names, named as the source's columns are, and which row to keep. With `last`, a
row whose key is already stored SHALL replace every stored row with that key and take its own place as the newest. With `first`, it SHALL be left out. Neither happens while a key column has never had a value. The same SHALL
hold between rows of one delivery. The rows that stay SHALL keep their order. A request that sets a key without naming `first` or `last` SHALL be `400`. No row that is
left out or replaced SHALL use any part of the source's row, text or memory limit, or cause another row to be dropped. A delivery that leaves nothing new SHALL answer as an accepted one, change
no rows and no columns, and start no pipeline. A source without a key SHALL add every row, as before this capability existed.

#### Scenario: Keep the newest row
- **WHEN** a source keyed by `id` that keeps the newest holds order 17 as "pending" and order 18, and order 17 arrives as "paid"
- **THEN** a run reads two rows: order 18, then order 17 as "paid"

#### Scenario: Keep the first row
- **WHEN** the same happens on a source that keeps the first
- **THEN** a run reads order 17 as "pending", then order 18

#### Scenario: An overlapping window
- **WHEN** a delivery holds the last 500 stored rows again and 100 new ones
- **THEN** the source holds 100 rows more, with either choice, and sending it once more changes the number of rows by none

#### Scenario: A full source
- **WHEN** a source at its row limit receives a row whose key it holds
- **THEN** it still holds the limit, and no other row was dropped

#### Scenario: Two deliveries at once
- **WHEN** two deliveries with the same new key are written at the same moment, on one or two server instances
- **THEN** one row with that key is stored

### Requirement: The settings can be changed without losing rows
The owner SHALL be able to set, change and remove the key and the setting while `webhookSource` is on for them (`403 FEATURE_OFF` otherwise). No such change SHALL change, remove or reorder a stored row:
rows that already share a key stay until a new row with that key arrives. After it, new rows SHALL be compared with all stored ones under the new key. A change made while deliveries arrive SHALL leave no row
compared under an old key; if the source keeps changing, it SHALL be refused with `503` and `Retry-After`, changing nothing. Two changes at once SHALL both hold. A switch to `incremental` and a key MAY come in one request, with the same result as one after the other. A switch to `replace` SHALL remove both settings and forget all ids, and
the page SHALL say so before. A key or
the setting in `replace` mode SHALL be `400`.

#### Scenario: A key set on a source with rows
- **WHEN** a source holding order 17 twice is keyed by `id` with "newest" and order 17 arrives again
- **THEN** setting the key changed no row, and after the delivery one row for order 17 remains

#### Scenario: A mistyped column
- **WHEN** a key names a column that no stored row has
- **THEN** the change is accepted and the page names that column

#### Scenario: Set during a delivery
- **WHEN** the key is changed after a delivery was read and before it is written
- **THEN** the delivery is stored under the new key

### Requirement: Form and page say what a repeat does
The form, for a source that adds rows, and the page SHALL offer the key columns, "Keep the newest row" (chosen at first) and "Keep the first row", and the setting to skip repeated deliveries (off at first). They
SHALL say, in the sender's own terms, what a repeated delivery does under the settings chosen: added twice only without a key, or while the source holds rows and a key column has never had a value; left out or replacing with one; skipped with the setting. With "newest" and the setting off they
SHALL say that a repeated delivery can put an older state back and point to the setting, and SHALL NOT block the choice. With "newest" they SHALL say that newest means the last to arrive.
While the source holds rows and a key column has never had a value, the page SHALL say neither, since nothing is compared; the edit form SHALL do the same while the columns in it are the saved ones, and with other columns SHALL say what the settings do
once each column has a value.
For the user's own system they SHALL say, with the setting on, that a repeat is only recognised by an `Idempotency-Key` header, that a delivery without one is treated as new, and that each new delivery needs its own value; the example request on the
page SHALL then show that header. No text SHALL present the setting as protection against someone who sends a captured request again.

#### Scenario: An own system with the setting on
- **WHEN** a source for the user's own system skips repeated deliveries
- **THEN** the page names the `Idempotency-Key` header, says what happens without it, and the example request contains it

#### Scenario: Newest without skipping
- **WHEN** a Stripe source keyed by `data.object.id`, which has had a value, keeps the newest and does not skip repeats
- **THEN** the page says that a retried event can put an older state back and names the setting that prevents it

#### Scenario: Nothing set
- **WHEN** neither setting is used
- **THEN** the texts about repeated deliveries are those from before this capability

