## ADDED Requirements

### Requirement: REST and webhook previews show the schema's columns
The preview of a REST source SHALL have exactly the columns schema detection finds in the same response, and SHALL be made from one
read of the source, with no request beyond it. The preview of a webhook source SHALL have every column of its stored schema, in both
sync modes, including a column held only by rows that are not shown or that were dropped. A column none of the shown rows holds SHALL be
null in the first shown object row. At most 10 rows SHALL be shown, and a source with no rows SHALL preview none. An element of a REST
response that is not an object SHALL be shown as it is and adds no column; when every shown element is such, no column is added. No previewed column SHALL hold a JSON object: an object the
schema keeps as one column SHALL be its JSON text.

The columns SHALL be in the order of the schema: in the reply, the keys of each row and the first object row holding every column; and on
the source page. A column that the page's saved schema does not have SHALL follow the ones it has.

#### Scenario: A REST column that starts after the shown rows
- **WHEN** a REST source answers 12 rows and the nested field `address.zip` first appears in row 11
- **THEN** the preview shows 10 rows and has the columns of the schema and of a run, `address.zip` being null, after one request

#### Scenario: A webhook column that starts after the shown rows
- **WHEN** a webhook source in `replace` mode holds a delivery of 12 rows and a nested field first appears in row 11
- **THEN** the preview, the stored schema and a run have the same columns

#### Scenario: A column only older deliveries hold
- **WHEN** a webhook source in `incremental` mode holds an old delivery with a column `a.old` and 10 newer rows without it
- **THEN** the preview shows the 10 newest rows and has `a.old`, with null

#### Scenario: A map stays one column
- **WHEN** a REST response's nested object is one column in the schema
- **THEN** the preview has that one column, holding JSON text

#### Scenario: A saved schema older than the data
- **WHEN** a REST source answers a column its saved schema does not have
- **THEN** the preview has it, after the columns the saved schema has on the source page

#### Scenario: Order
- **WHEN** a source has the columns `Zip`, `a10`, `a2` and `age`
- **THEN** the source page lists them in the preview in the same order as in its schema

#### Scenario: A Google Sheets range
- **WHEN** a `header_row` source is previewed
- **THEN** it has the columns of its header row, a blank cell being null
