# HEL-2212: Reading JSON with specially chosen field names can tie up the backend

## Description

When a REST source returns an object with thousands of field names chosen to clash inside a hash table, turning it into rows gets slow very quickly. A signed-in user could point a source at a server they control and tie up the backend for everyone. Ordinary APIs are not affected.

Measured in a throwaway test, with one object:

| Field names | Finding nested maps | Building the row | Working out column types |
| -- | -- | -- | -- |
| 2,000 | 30 ms | 26 ms | 109 ms |
| 4,000 | 66 ms | 76 ms | 216 ms |
| 8,000 | 291 ms | 374 ms | 958 ms |

8,000 names is roughly 250 KB. Doubling from 4,000 to 8,000 cost 4 to 5 times as much, so a reply of several MB might take minutes. Nothing larger has been measured.

## Acceptance criteria (Done when)

* A reply like this is refused quickly, with a clear message, or read in time that grows in step with its size.
* The same holds for every source type that turns JSON into rows, and for JSON inside pipeline steps. List which paths were checked.
* It is known whether the 30-second read limit covers this work. If it does not, say so on the ticket.
* Ordinary wide replies still read as they do today.
* Tests fail on today's code.

## Agent notes

* The three columns are `detectMapPaths`, `jsRowToRow` and `inferSchemaFromRows`.
* HEL-2203 adds a same-hash name check for header rows and BigQuery columns (`SourceReadLimits`, `MaxSameHashNames`). Reuse it. Count distinct names without hashing them.
* HEL-2205 changes `JsonFlattener`, so start after it merges.
* `ConvertFormatStep` has the same problem in `header.distinct` and `keys.toSet`. The first took 2.0 s for one cell at the size limit, and it repeats for every row. The second is not measured. Fix both here.
* Not checked: whether parsing the JSON itself, including Helio's own API request bodies, has the same weakness. Check the spray-json version in use.
