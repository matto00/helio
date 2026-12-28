# First test against a real account

Nothing here has run against Snowflake. Do this before `snowflakeSource` is turned on for anyone else. The launch condition (samples
load only when asked, HEL-2288) ships in the same change as the source.
Use a service user with only a read role (`docs/snowflake-sources.md`). Turn the flag on for the owner tier only. You paste the key
into the form yourself; no agent handles it.

Tick each line, or write down what you saw.

## Sign-in

- [ ] Test connection succeeds with your organization-account identifier.
- [ ] If the account name has `_`, both the `_` form and the `-` form work.
- [ ] A locator identifier (`xy12345.region.cloud`) works, if you have one.
- [ ] The source's `config.keyFingerprint` in `GET /api/data-sources` equals `RSA_PUBLIC_KEY_FP` in `DESC USER`. Only the API
      response has it; the app does not show it.
- [ ] A wrong user gives a sign-in message, not a server error.
- [ ] A network policy refusal, if you have one, shows Snowflake's message.

## Cost

- [ ] With the warehouse suspended, Test connection leaves it suspended. Check the warehouse's state after.
- [ ] Create works. Note whether the warehouse started for the `LIMIT 0` query.
- [ ] Open and edit a pipeline over the source, select steps and open an Output: query history shows nothing new. "Read a sample"
      then adds one `EXPLAIN` and one query.
- [ ] Run twice with no data change. The second query comes from the result cache (query history shows no warehouse time).

## Reading

- [ ] Query history shows `EXPLAIN` first, then your query as written, both tagged `helio`.
- [ ] The column types match after Create.
- [ ] One column each of `DATE`, `TIME`, `TIMESTAMP_NTZ`, `TIMESTAMP_LTZ`, `TIMESTAMP_TZ` and `BOOLEAN` previews correctly.
      If Snowflake ignored the output formats Helio asks for, you would see numbers as text in date, time and timestamp columns,
      such as `19782` for a date or `1709211909.123456789` for a time of day or timestamp. Dates would never be wrong, only unread.
      Report it: the reader must change.
- [ ] No read fails with "more than 8 MiB of rows before their column names". Helio expects each reply to name its columns before its
      rows; if Snowflake sends the rows first, only some thousands fit. Report it: the limit must change.
- [ ] A query with more rows than the row cap returns exactly the cap and says it was cut.
- [ ] A result large enough for several partitions (some 100,000 wide rows with a row cap of 25,000) reads without errors.

## Stopping

- [ ] A query that runs longer than 30 seconds (for example a large cross join) fails with the timeout message, and query history
      shows it cancelled.
- [ ] A refused query (`SELECT * FROM NO_SUCH_TABLE`) shows Snowflake's message.
