# Formats and modes (HEL-2284, task 4.3)

The fault: a column, a nested object's shape, a type or nullability that only settles after row 100 differs between the schema or preview
and a run. "Same fault" is about code before the fix. Tests are in `ObjectRowWindowBehaviours`, run for both vendors.

| Format | One file | Prefix | Pattern | Newest object |
| --- | --- | --- | --- | --- |
| JSON array | **same fault**: late nested column, struct to map, map to struct, late type, late nullability | **no fault**: "through a prefix" | **no fault**: "through a pattern" | **no fault**: "through the newest object" |
| NDJSON | **same fault**: late nested column | **no fault**, no separate test | **no fault**, no separate test | **no fault**, no separate test |
| CSV | **same fault**: late text in a date column, late empty cell. Column names: not applicable (the header fixes them) | **no fault**, no separate test | **no fault**, no separate test | **no fault**, no separate test |
| Parquet | **same fault**: null then a number, whole then fractional, MAP keys that change | **no fault**, no separate test | **no fault**, no separate test | **no fault**, no separate test |

- The three tested other-mode cells use a late nested column only. They were written after the fix, so they were never run on the old
  code; the union read used the row cap there already (by the code). Each is shown failing under a window of 100 put into the union read
  (`evidence/faults/fault-1-union-window.patch`).
- "No fault, no separate test" rests on reading the code only: all formats of a prefix, pattern or newest source go through the same
  `ObjectUnionRead` and `ObjectRowUnion` with the source's row cap (`ObjectStorageDriverCore`), for inference, preview and run.
