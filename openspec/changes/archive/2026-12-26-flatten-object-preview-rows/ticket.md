# HEL-2268: Preview of a single JSON file from GCS or S3 shows nested objects as text instead of dotted columns

## Description

Previewing a GCS or S3 source that reads one JSON file shows a nested object as JSON text in one column, while the source's
schema lists dotted columns such as `address.city`. The preview and the schema disagree, which goes against the
`nested-json-flattening` spec.

The preview endpoint already behaved this way. HEL-587 is the first change to show that preview in the app. Reported by the
HEL-587 lane; reproduce it first.

Priority: Medium. Fix it before `gcsSource` or `s3Source` is turned on for users.

## Acceptance criteria

- The preview of a single JSON file has the same columns as the schema and as a run.
- The prefix, pattern and newest-file modes are checked for the same thing.
- A test compares preview, inference and run columns for one nested file.

## Scope notes (from the driver)

- Reproduce first with a failing spec against a local fake object store; stop if it does not reproduce.
- Use the one existing flattening; write no second one.
- Check every source kind that previews JSON (REST, webhook, GCS, S3; single, prefix, pattern, newest) and report a table of
  preview, schema and run columns. Fix the ones with the same cause; report the others.
- The read and column limits still hold for a preview. Test a file over a limit and say what the user sees.
- The flags `gcsSource` and `s3Source` stay off. No migration. No frontend change is expected.
