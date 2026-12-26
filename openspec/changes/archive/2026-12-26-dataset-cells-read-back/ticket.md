# HEL-2270: A dataset cell with an extreme number or the character U+FFFF is stored but can't be read back

## Description

A `dataset` source accepts a cell that holds the character U+FFFF. The stored text then can't be parsed again, so reads
of that source fail until the cell is replaced. The character is very rare in real data. Nothing leaks, and other
sources are not affected. (The title also names extreme numbers.)

Found by the final review of HEL-604, which fixes the same fault for webhook deliveries. The likely cause is that
spray-json uses U+FFFF as its end-of-input marker; confirm that first.

Priority: Medium. Follow-up of HEL-604.

## Done when

- A write that holds a character the store can't read back is refused with a clear message, by the same rule HEL-604 uses.
- Rows from REST, SQL and saved pipeline runs are checked for the same fault, and the result is written down.

## Brief from the driver (claims are verified on this branch)

- Reproduce both faults first, red: U+FFFF in a cell, and an extreme number (a huge exponent).
- Every way into a dataset counts: create, append, replace, cell edit, schema change, form submissions, public or shared
  forms, CSV import, MCP tools, pipeline writes into a dataset.
- A refused write names the row and the column, never quotes the value, and stores nothing of that write.
- Check REST, SQL, CSV, GCS, S3 rows and saved run rows (`node_snapshots`); write the result down in a table. Fix what
  has the same cause and is small; report the rest.
- Say whether a user can repair a cell that is already stored. If not, propose the smallest way out.
- No migration, no clean-up of stored data, no query against production.
