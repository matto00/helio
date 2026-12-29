# HEL-2316: GCS and S3 sources: let the user edit a saved source's settings

## Description

Priority: Medium. Labels: Follow-up.

Several messages for GCS and S3 sources tell the user to lower or raise the source's row cap. A saved GCS or S3 source can't be edited, so the only way to follow the advice is to create a new source and rebuild what uses it. Reported by the HEL-2284 lane; check it first.

Fix this before `gcsSource` or `s3Source` is turned on for users.

## Done when

* The row cap of a saved GCS or S3 source can be changed in the app and over the API. Say in the plan which other settings (object, prefix, pattern) can be changed too, and why the rest can't.
* Changing where the credential is used follows the existing rule: moving a Connector to another address asks for the credential again.
* The schema and the preview follow the change, and pipelines that use the source keep working or say what broke.
* No message advises something the user can't do.

origin_kind: followup
origin_ticket: HEL-2284

## Comment by the driver agent

Written by the driver agent, who also wrote this ticket. How to read three of its lines, settled during planning:

* **Which settings:** the row cap, the object, prefix or pattern, one file or several, all or newest, and the format can be edited. The bucket, the S3 region and endpoint, and the key can't, because they decide where the stored key is used. Changing those needs a new source, and the form says so.
* **"Moving a Connector to another address asks for the credential again":** these sources have no Connector, and an edit has no way to enter a key. Refusing the move meets this line. It is stricter than asking again.
* **"No message advises something the user can't do":** this includes the BigQuery and Snowflake texts that advise a lower row cap. They get correct wording here. Making those sources editable is HEL-2321.

A failed read after an edit behaves as it does for REST and SQL sources: the edit is saved, the old columns stay, and the user sees that the source could not be read.

## Second comment by the driver agent

Written by the driver agent, who also wrote this ticket. One more line settled, this time during the build:

* **"Pipelines that use the source keep working or say what broke":** the pipeline's analysis naming the missing column meets this line. A run that uses a missing column still succeeds without saying so. The lane reports that this was already so for every kind of source, so it is not fixed here. HEL-2322 covers it.
