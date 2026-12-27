## Evaluation Report — EVAL_CYCLES=2 (evaluation-4.md)

Reviewed commit `689a1b9016f9d378578ec6f09247d412d4e27b2b` (since the last review: `9075a3ed5..689a1b901`), live base `538c5bc97a241da7bc99f8e9daf24ef0a9c788b7`.

### Phase 1: Spec Review — PASS

Issues: none. The three change requests of `evaluation-3.md` are fixed:

| # | Request | Result |
| --- | --- | --- |
| 1 | A value at the end of the text, or cut inside a character | Fixed: the text itself is searched literally, so a last `%` or `\` cannot hide the value, and a cut-off escape yields no byte |
| 2 | A bound on the cost | Fixed: at most 13 decoded forms, each searched in linear time |
| 3 | Nested escaping | Fixed for two layers; three or more are named as not covered |

**The limits are stated truthfully.** Each claim of `design.md` D3 was compared with the code: the three decoders, the depth, the 13 forms, the 8-byte rule at the end of the text, the treatment of invalid and cut-off escapes, and the list of what
is not covered. `docs/secrets-inventory.md` says what is kept in memory and for how long, and makes no claim about coverage, so it needed no change.

**The omitted fuzz (each character of one value spelled by a different encoder): the omission is right.** An encoder treats a whole string by one rule. It may leave some characters alone and escape others, and each decoder handles that, because it
leaves what is not an escape as it is. A true mix would need an encoder that escapes one `/` as `\/` and the next as `%2F` in the same pass. The design names this case as not covered. The replacement fuzz tests what servers do, and the
evaluator's own version below, written with separate encoders, agrees with it.

### Phase 2: Code Review — PASS

Probe specs were run in a throwaway worktree of the reviewed commit.

| Question | Result |
| --- | --- |
| Two layers of real encoders (raw, spray, PHP, Python and HTML-safe JSON, `encodeURIComponent`, `encodeURI`, form) | 25,000 random values of all printable characters but `~`, and non-ASCII ones, weighted to `%`, `\`, `/`, `+`: redacted whole at the start, in the middle and at the very end |
| The same texts cut short | 54,705 cuts with at least 8 bytes of the value before them, inside escapes included: all redacted |
| A raw body cut at every byte | 3,000 values: all redacted |
| Overlapping and repeated values | Correct |
| Text without a value | 20,000 texts come back as the same string |
| Cost, 4,096-character text and three values of about 16,384 characters | At most 1.3 ms warm over 24 hostile inputs, among them the ones that took up to 1.2 s before |
| `bearer` and `api_key` test messages and errors | Unchanged on 20,000 texts |
| Google Sheets errors and test messages | No token left readable on the same texts. An echoed `Bearer <token>` is one `[redacted]` again |

Gates, run by the evaluator:

| Gate | Result |
| --- | --- |
| lint, `format:check`, schema drift, OpenSpec hygiene, Scala quality | exit 0 |
| Backend: this change's specs, every REST spec, connection test, connector, completion, retirement, Google Sheets, BigQuery and read-limit specs (106 suites) | 1,128 passed, 0 failed |
| Jest, typecheck, frontend build | Not repeated: no file under `frontend`, `helio-mcp`, `schemas`, `shared-test-fixtures` or `e2e` changed since the full run of `evaluation-2.md` |

The red runs (`08`, `09`) and the four new mutations each show failing cases. The merge of `main` brings only its own image-build files. `RedactionMatcher.scala` is 242 lines.

### Phase 3: UI Review — N/A

No frontend, route or schema file changed since the UI review of `evaluation-2.md`.

### Overall: PASS

### Non-blocking Suggestions

- `RedactionMatcher`: a value made only of replacement characters (U+FFFD) has no bytes left after `viewOf`, and the search then throws an index error. Nothing leaks and no real secret looks like that, but the API's error text would be lost. Drop
  needles without bytes, as `wanted` does for empty values.
- `red-run/mutation-10-unicode-branch.txt`, `mutation-11-backslash-branch.txt` and `mutation-12-percent-branch.txt` test code that no longer exists and share numbers with the new files. Deleting them would avoid confusion.
- The list of what is not covered could add a value that the server itself shortened in the middle of its text ("tok-AAAA...").
