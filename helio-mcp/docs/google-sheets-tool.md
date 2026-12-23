# `create_google_sheets_data_source` (HEL-514)

`POST /api/sources`, `type: rest_api`, `config.parameters`. Creates a Google Sheets source from
`{name, spreadsheetId (an ID or a Sheets URL), tab, range}`. It reuses the user's Google Sheets connector, or creates one, and returns
the same envelope as `create_rest_data_source`. It accepts no credential: reads use the user's own Google grant, which only the web
app can make, so a first read that fails with no grant carries a `note` saying so. The note never depends on the wording of `fetchError`; it comes
from the grant status route.

Google Sheets is a feature flag (**HEL-2216**, `docs/feature-flags.md`), off for every tier until it is turned on. While it is off for the
account, the backend answers the connector create and the source create with `403 {"message": "Google Sheets is not available for your
account", "code": "FEATURE_OFF"}`; the tool reports it as an error with that message and makes no further call (no source is created). The
refusal is the backend's: this tool holds no rule of its own. Where the flag is on but `HELIO_APP_URL` is missing, Connect answers "Google
Sheets is not available yet", the note says so, and the tool still creates the source. (A missing `GOOGLE_SHEETS_REDIRECT_URI` turns the
flag off, which is the `403` above.)

Reads are bounded (**HEL-2203**, `SourceReadLimits` in the backend): the first 1,000 rows (the source's row cap), at most 1,000 columns,
column names of at most 1,000 characters, at most 750,000 cells (columns times rows read), at most 16,777,216 name characters (name characters times rows read) and at most 8
column names sharing a hash code. A range over a bound is refused with a read-limit message in `fetchError` (the source exists), and `rowCapNotice` says when the
sheet holds more rows than are read.
