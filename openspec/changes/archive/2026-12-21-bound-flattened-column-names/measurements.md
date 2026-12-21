# Measurements (task 3.4)

Every number comes from the shipped code (`SchemaInferenceEngine.inferSchemaFromRows`, `JsonFlattener.detectMapPaths`/`leaves`, `PipelineRowJson.jsRowToRow`),
driven by `backend/src/test/scala/com/helio/testsupport/NameBoundMeasure.scala` in a plain `java -Xmx1536m` process (commit `a3b507f4a` plus that file).
Machine: 12 CPUs (Ryzen 5 7600X), OpenJDK 21.0.13. Runner output is in `measurement-runs/`, saved by redirect and copied here unchanged.

## (i) 16 at once, each at the limit, 256 MB of other live data held, `-Xmx1536m` (`measurement-runs/measure-i.txt`)

Each run parses the reply, infers (or flattens to engine rows), writes the result as JSON and takes its UTF-8 bytes.

| Key (counted length 4,000) | Path | Fields at the limit | Result |
| --- | --- | --- | --- |
| 4,000 CJK characters | schema, JSON, UTF-8 | 1,064 | 16 ok, 0 out of memory |
| 4,000 CJK characters | engine rows, JSON, UTF-8 | 1,064 | 16 ok |
| one CJK + 666 control characters | schema, JSON, UTF-8 | 1,065 | 16 ok |
| one CJK + 666 control characters | engine rows, JSON, UTF-8 | 1,065 | 16 ok |

Pass.

## (ii) One read of 930,000 four-character fields, `-Xmx1536m` (`measurement-runs/measure-ii-a.txt`, `measure-ii-b.txt`)

The default limits admit 930,000 four-character fields in an 8 MiB reply. Nested shapes sit under a 13-character parent (counted), the longest the distinct
total admits at that count (930,000 x 18 = 16,740,000 <= 16,777,216). Wall time is one read, parse included.

| Shape | Schema path | Row path |
| --- | --- | --- |
| flat twin | ok, 4.2 s | ok, 2.2 s |
| letters | ok, 4.6 s | ok, 2.2 s |
| CJK | ok, 4.4 s | ok, 2.5 s |
| one CJK + capitals | ok, 4.8 s | ok, 2.5 s |
| one CJK + control characters | ok, 3.9 s | ok, 2.4 s |

The fewest fields with the longest names, at both limits (197,000 fields under an 80-character parent: distinct 16,745,000, repeated 4,137,000): letters, CJK,
CJK + capitals and CJK + control characters on the schema path, CJK and control characters on the row path: all ok, 0.7 to 1.6 s.

1,000 rows sharing 930 names of exactly the allowance (59-character parent): letters schema and rows, CJK schema: all ok, 1.0 to 1.4 s (names counted once in the
distinct total).

Pass: every nested shape completes where its flat twin does.

## (iv) The real Sleeper player dictionary (`measurement-runs/measure-iii-iv.txt`)

`GET https://api.sleeper.app/v1/players/nfl`, downloaded once by the design gate (14,664,983 bytes) and read here as one reply (one row): accepted, 0 map paths,
and inference completes in 3.4 s under `-Xmx1536m`. The design gate counted 10,848,794 distinct characters and 0 repeated text for it, under both limits.

Pass.

## (iii) Added time on 25,000 rows x 60 nested fields (`measurement-runs/measure-iii-iv.txt`, `measure-iii-more.txt`)

`detectMapPaths` now, against the classification it replaced (kept as `LegacyFlattening.detectMapPaths`), as a share of flattening's own time (that
classification plus `leaves` over every row). Twelve measured iterations over three processes: added 13.8, 12.5, 26.3, 5.2, 5.9, 15.6, 9.3, 12.6, 3.0, 13.9, 9.8 and
24.2 per cent, mean 12.7 per cent. One single iteration (26.3) is above 25 per cent; it is within the run-to-run spread of the legacy classification itself (329 to 395 ms). The mean
and every process's median are under it.

Pass (mean 12.7 per cent against the 25 per cent bound), with the spread stated.
