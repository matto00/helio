# Snowflake sources

A Snowflake source reads the result of one query from your account. Helio calls Snowflake's SQL REST API over HTTPS and signs in
with a key pair. The feature is behind the `snowflakeSource` flag, which is off (see [feature-flags.md](feature-flags.md)).

None of this has run against a real Snowflake account yet. It is built from Snowflake's documentation and tested against a stand-in.

## Set up a user for Helio

Make a service user that holds one role, and give that role read access only. The role is what limits what a query can do.

```sql
CREATE ROLE HELIO_READER;
GRANT USAGE ON WAREHOUSE HELIO_WH TO ROLE HELIO_READER;
GRANT USAGE ON DATABASE SALES TO ROLE HELIO_READER;
GRANT USAGE ON SCHEMA SALES.PUBLIC TO ROLE HELIO_READER;
GRANT SELECT ON ALL TABLES IN SCHEMA SALES.PUBLIC TO ROLE HELIO_READER;

CREATE USER HELIO_SVC TYPE = SERVICE DEFAULT_ROLE = HELIO_READER DEFAULT_SECONDARY_ROLES = ();
GRANT ROLE HELIO_READER TO USER HELIO_SVC;
```

`DEFAULT_SECONDARY_ROLES = ()` matters. The default is `('ALL')`, which adds every other role granted to the user to each query.

Helio refuses queries that could write, and it asks Snowflake to compile each query as a subquery before running it. It cannot see
inside a function. A table function, an external function, a sequence or a billed AI function that the role may call will run.

## Make the key

```bash
openssl genrsa 2048 | openssl pkcs8 -topk8 -inform PEM -out rsa_key.p8 -nocrypt
openssl rsa -in rsa_key.p8 -pubout -out rsa_key.pub
```

Put the public key on the user. Leave out the `BEGIN` and `END` lines and join the rest into one line.

```sql
ALTER USER HELIO_SVC SET RSA_PUBLIC_KEY = 'MIIBIjANBg...';
```

Give Helio the contents of `rsa_key.p8`. It must be an unencrypted PKCS#8 RSA key of at least 2048 bits. Helio stores it encrypted,
never shows it again and never sends it to Snowflake: each request carries a token signed with it, valid for five minutes.

The key's public fingerprint is shown in the source's settings ("Edit settings"), and the create response and
`GET /api/data-sources` carry it as `config.keyFingerprint`. It equals `RSA_PUBLIC_KEY_FP` in `DESC USER HELIO_SVC`.

## Change a saved source

The source's owner can change its query, database, schema and row cap: in the app under "Edit settings", with
`PATCH /api/data-sources/:id` and a `config`, or with helio-mcp's `update_data_source`. The account, user, warehouse, role and key
are fixed. To change one of them, create a new source. Another query can read anything the role (with the user's default secondary
roles) can read, and an access token with full access can change the query as a signed-in session can.

Saving a change does not contact Snowflake, so the source keeps its old columns until they are read again. Reading them runs the
query with `LIMIT 0`, which can start the warehouse.

- In the app, "Save and re-read" saves the change and then reads the columns. A row cap change alone reads nothing.
- Over the API, call `POST /api/sources/:id/refresh` after the `PATCH`. helio-mcp has no tool for this.
- If the columns are old (the source was edited over the API or by an agent, or reading them failed), open "Edit settings" and
  press "Re-read columns". It says the cost first, then reads with the saved settings.

## The source's fields

| Field                 | What to enter                                                                |
| --------------------- | ---------------------------------------------------------------------------- |
| Account identifier    | `myorg-account123`, or a locator such as `xy12345.us-east-2.aws`. Not a URL. |
| User, warehouse, role | The names as Snowflake shows them, usually in capitals.                      |
| Database, schema      | Optional.                                                                    |
| Query                 | One `SELECT` or `WITH` query.                                                |
| Row cap               | Optional, up to 25,000. Without it a run reads 1,000 rows.                   |

Enter the account identifier alone: a host name ending in `.snowflakecomputing.com` or `.cn` is refused, as a URL is, because
Helio adds the domain itself. Private connectivity (`privatelink`) accounts and accounts in China regions are refused.

## Network policies

Helio has no fixed outbound IP address. If your account or user has a network policy that only allows listed addresses, Snowflake
refuses Helio and Helio shows Snowflake's message.

## What costs credits

Snowflake bills a warehouse per second, with at least 60 seconds each time it starts.

| Action                                                         | Can start your warehouse                      |
| -------------------------------------------------------------- | --------------------------------------------- |
| Test connection                                                | No. Snowflake only compiles the query.        |
| Create, infer schema, refresh                                  | Assume yes. The query is sent with `LIMIT 0`. |
| Preview of the source                                          | Yes.                                          |
| "Read a sample" (or its refresh) in the pipeline editor        | Yes, once per press.                          |
| A pipeline run, scheduled, by hook or by hand, dry runs too    | Yes, every run.                               |
| Opening or editing a pipeline, selecting a step, Output editor | No.                                           |

Opening or editing a pipeline does not read the source: the editor shows that the sample is not loaded and offers to read it. A sample
that was read is reused for every step until the page is reloaded. A step preview or Output preview does not read it either, and writing
a dataset row or delivering to a webhook does not start a run of a pipeline that reads it.

The owner of a pipeline that uses your source, and anyone you or they shared it with as an editor, can read a sample and run the
pipeline. Those reads run on your credits. A viewer cannot.

Snowflake answers an identical query from its result cache for 24 hours while the data is unchanged. Every read of a source sends the
same query and settings, so some of these reads cost nothing.

### Schedules

An X-Small warehouse costs 1 credit an hour. An hourly schedule that starts it every time costs at least 0.4 credits a day. With the
default `AUTO_SUSPEND` of 600 seconds the warehouse also idles for 10 minutes after each run, about 4.4 credits a day. Larger
warehouses cost more in proportion.

Keep the bill small:

```sql
ALTER WAREHOUSE HELIO_WH SET AUTO_SUSPEND = 60;
CREATE RESOURCE MONITOR HELIO_MONITOR WITH CREDIT_QUOTA = 20 TRIGGERS ON 100 PERCENT DO SUSPEND;
ALTER WAREHOUSE HELIO_WH SET RESOURCE_MONITOR = HELIO_MONITOR;
```

A warehouse used only by Helio makes its cost easy to see. Every statement carries the query tag `helio`.

## Time limits and cancelling

A read for a test, create, schema read, refresh, preview or sample stops after 15 seconds. A pipeline run stops after
30 seconds. A suspended warehouse needs time to start, which counts. If a read times out, try again.

When Helio stops waiting for a statement it asks Snowflake to cancel it, once. A cancel can fail. Every statement also carries the
time that was left as its own timeout, so Snowflake stops it then. You may be billed for the statement until that moment, and then for
the warehouse until it auto-suspends.

## Limits

- One read holds at most 192 MB of values and receives at most 256 MiB of replies.
- One value may be at most 4,000,000 characters.
- Two columns may not have the same name.
- A query over `INFORMATION_SCHEMA` does not work: Snowflake cannot compile it the way Helio checks queries.
- Staged files (`@stage`, or a cloud storage address after `FROM`) are refused.
- A query may not contain `->>` or `SYSTEM$`, even inside a string or a comment, or the words `create`, `drop`, `alter`, `delete`,
  `insert`, `update` or `truncate`.

## Types

Whole numbers become `integer`, other numbers `float`, booleans `boolean`, timestamps `timestamp` in UTC. A `TIMESTAMP_NTZ` value,
Snowflake's default, has no time zone and is read as UTC. Everything else becomes `string`: dates as `YYYY-MM-DD`, times as
`HH:MM:SS`, semi-structured values as JSON text.
