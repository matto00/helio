# HEL-2288: Pipeline editor: load Snowflake and BigQuery samples only when asked

## Description

Opening a pipeline, selecting or changing a step, and Output previews after a run or save all read the source by themselves. For Snowflake each read can start a warehouse, which bills at least one minute. For BigQuery each read can bill up to 1 GiB. The source owner pays, even when someone they shared the pipeline with opens it.

Decision (Matt, Dec 26): these samples load only when the user asks. This must be done before `snowflakeSource` or `bigquerySource` goes on for users. HEL-542 builds Snowflake with the flag off and a cost notice in the form.

## Acceptance criteria

- For a pipeline that reads a Snowflake or BigQuery source, nothing in the editor queries that source until the user asks. The place shows that the sample isn't loaded and offers to load it.
- A sample that was loaded is reused while editing, instead of being fetched again for each step, where that is correct.
- Other source kinds behave as today.
- Which kinds cost money per read is declared in one place, so that a new kind can't be forgotten.
- The assistant and MCP previews are checked for the same thing.
- A test counts the requests to a fake source while opening and editing a pipeline.
- Checked in both themes at 1280 and 390 px.

The places found so far are `useSourceSamples`, `useStepPreviewFetch` and `refreshVisibleOutputPreviews`; check for others.

## Driver constraints

- Snowflake (HEL-542, PR #1599) lands first. Its entry is added and tested only after it is on main; everything else is built now.
- The button text says that it reads the source. Never show an old sample as current after the source or its query changed.
- The request-count test is shown red against today's behaviour first, and counts under React StrictMode too.
- No migration.

origin_kind: followup
origin_ticket: HEL-542
