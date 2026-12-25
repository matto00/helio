## Context

HEL-583 lists a bucket under a prefix and reads the matches as one union. `ObjectSelection` is the seam: listing in, objects
to read out. Everything after it (permit, pinned read, parse, row cap, rows pool) already works for one selected object.
Listings arrive in name order, 1,000 names a page, 10 pages at most; the union stops listing at 201 matches.

## Goals / Non-Goals

**Goals:** one documented "newest" rule, the same on every path and both vendors; never an older file read silently; today's
behaviour proven and unchanged by default.
**Non-Goals:** append or dedupe (HEL-428, HEL-606), a schedule, editing a stored config (refused for these kinds today and
still), more than 10 list pages, naming the file in run records.

## Decisions

**D1 Config.** Optional `refreshMode: "same" | "newest"` (the ticket's name) on both configs, payloads, codecs and schemas.
- `same` and absent mean the same thing; `same` is accepted on write and stored as absent, so there is one stored form, old
  configs round-trip byte for byte, and responses only ever carry `newest`.
- `newest` without `objectMatch` is `400` ("needs a prefix or a pattern"). Any other value is `400`. An unknown or non-string
  stored value is kept and fails every read's validation, as `objectMatch` does; it never falls back to the union.
- It composes with `objectMatch`: `objectMatch` says which objects match, `refreshMode` says whether all of them or only the
  newest is read. Rejected: `objectMatch: "newest"` (cannot say prefix or pattern).

**D2 The rule.** Newest = latest write time; equal times: the later key in UTF-8 byte order wins.
- Time, not name: names do not sort by date in general (`export-9` against `export-10`, `12-31-2026`), and "the export that
  just landed" is what the user means. A corrected file uploaded again under its old name is then picked up.
- The cost, stated in the form and docs: uploading an OLD file again makes it the newest. A user who backfills should use a
  separate prefix. Rejected: last name (silently stuck on the wrong file when names do not sort).
- GCS `timeCreated`, not `updated`: `timeCreated` is when this generation's content was written; `updated` also moves when
  only metadata changes, so a label on an old file would make it "newest". S3 has only `LastModified`, with one-second
  resolution (hence the tie rule); for a multipart upload AWS sets it when the upload starts. Documented.
- What counts: keys ending in `/` and zero-byte objects never do (as in the union), so an export that lands empty leaves the
  previous file as the newest; the form and docs say so. Any other match does. If the newest one
  has an unknown extension, is over the size cap or cannot be read, the read FAILS; the next-newest is never taken.

**D3 Listing.** `ObjectRef` gains `written: Option[Instant]`. The GCS `fields` ask for `timeCreated`; the S3 parser reads
`LastModified` (twice in one entry is refused, like the other elements). Both parse one strict form: UTC, `Z`, optional
fraction of 1 to 9 digits, a real date. Anything else is `None`. A union ignores `None`, so a store that sends no time keeps
working there; in newest mode a counted match with `None` is a curated error, because it might be the newest.

**D4 Selection.** The page walk (tokens, order check, deadline) becomes one private function used by both modes, so they
cannot drift. `newest` consumes every page, holds one candidate, and has no early stop. If the 10th page still names another
page, it returns `NewestNotCertain`, also when nothing matched so far. Exactly 10 pages is fine. No match over a complete
listing is `NoMatch`. The order check stays (a repeated or shuffled listing is refused as today). One function yields the
newest object for the connection test and for reads. The union's bounds (200 objects, 64 MiB) do not apply.

**D5 Reading.** `ObjectReadPlan` gets the mode; the selected object goes through `ObjectUnionRead` as a selection of one, with
`leftOut = false`. So it is pinned to the listed generation or ETag (changed meanwhile = the existing "changed or removed"
error), capped, charged and typed as a union read is, and infer, create and refresh read the run's row cap. Row-cap
truncation is reported by today's row-cap clause; `objectsRead` is never set. A newer object that lands after the listing
is picked up by the next read.

**D6 Messages.** They stay input-free. HEL-583 kept names out because these texts reach run records and logs, which people
other than the source's owner may see. New texts in `MultiObjectMessages`, registered in `isMessage`: `NewestNotCertain`
("The bucket lists more names than one read covers (10 pages of up to 1,000), so its newest file cannot be told for certain;
use a narrower prefix or pattern"), `NoWriteTime`. The two
config texts (unknown value; `newest` without `objectMatch`) are validation messages, not read limits, and live in
`ObjectRefreshMode` as `ObjectMatch.InvalidMessage` does today. The
`Object n (in name order): ` prefix would be wrong here, so an object's own error is prefixed `The newest object: `, which
`withoutObjectPrefix` also strips. The create/infer `readNotice` for a row-cap cut says "The newest matching object holds more
rows ...".

**D7 Showing the file.** The name goes in a field, not a message, and only where the caller owns the source:
`GET /api/sources/:id/preview` (`findByIdOwned`) gains optional `newestObject: { key, writtenAt }` (`writtenAt` ISO 8601 in UTC), set only in newest mode,
carried by `FetchOutcome.newestObject`. The run path drops it: run records and samples reach people a pipeline is shared
with, who may not know the bucket's paths. The source detail panel today answers "Preview is not supported" for these kinds
though the endpoint serves them; it now calls it for `gcs` and `s3`, and above the rows shows "Read <key>, written <time>.
The next run picks the newest file again." The sentence matters: a preview shows the current pick, not what the last run read. Rows and
line are one state, cleared together when the source changes (today nothing clears the rows), and an answer for a
source that is no longer shown is ignored (a read may take 15 s). `helio-mcp`'s preview type
gains the optional field.

**D8 Refresh, failure and changing columns.** Unchanged code, now proven for both modes: `refreshGcs`/`refreshS3` infer first
and write the source's `inferred_schema` only on success, so a failed refresh leaves the stored schema and the row count of
sources as they were; a failed run leaves the last good run's output in place. Refresh with no new object reads the same
object and stores the same schema. When a new file has other columns, a run reads the file as it is; the stored schema
follows at the next refresh; a step or output that names a vanished column behaves exactly as for any other source whose
columns change (REST, SQL). One test pins that outcome for a newest source and the README states it.

**D9 Boundary with incremental sync.** Every read is a full reload that replaces. `newest` keeps no marker of what it read
before and does not append; files between two reads are never seen. `supportsIncremental` stays false for both kinds. Append
(HEL-428, HEL-606) must be its own setting, not a third `refreshMode`, and must refuse a source with `newest`. In the README.

**D10 Frontend.** `ObjectPathFields` shows a second `Select`, "Of these, read", for a prefix or pattern: "All matching files" /
"Only the newest file"; choosing "One file" sends no `refreshMode`. In newest mode the path hint says the newest matching file
is read, gives the rule in one sentence including the re-upload case, says empty files are skipped, keeps the list permission, and drops the Parquet
"about 10 files" advice. Location text: "(newest file under this prefix)" / "(newest file matching this pattern)".

## Risks / Trade-offs

- A prefix that grows past 10,000 names starts failing. Intended: the error says how to fix it, and dated prefixes avoid it.
- A listing takes up to 10 sequential requests inside the 15 s deadline; at 150 ms each that is 1.5 s.
- S3's clock and times are the store's own; a wrong store clock picks the wrong file, and the preview line shows it.
- HEL-604 and HEL-2256 edit some of the same files; hunks there stay small.
- Known gap, unchanged: the endpoint returns a single object's nested JSON unflattened, so its preview cell shows JSON text
  where the schema lists dotted columns. Union and newest previews are flattened. Reported to the driver as a follow-up.

## Planner Notes

Self-approved: the field name and its values, time over name, `timeCreated`, preview as the one place that names the file,
and enabling Preview for these two kinds. No new dependency, migration or flag.
