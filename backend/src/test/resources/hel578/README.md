# HEL-578 Parquet fixtures

Read by the object-format specs in `backend/src/test/scala/com/helio/services/sources/formats/`.

Regenerate (from the repository root; any empty output directory works, then copy over this one):

```bash
python3 -m venv /path/to/venv
/path/to/venv/bin/pip install -r backend/src/test/resources/hel578/requirements.txt
/path/to/venv/bin/python backend/src/test/resources/hel578/gen_parquet_fixtures.py backend/src/test/resources/hel578
```

The writer is deterministic except for the two encrypted files (`enc_*.parquet`, random keys and nonces per run): two runs with
pyarrow 26.0.1 produced byte-identical files for every other fixture (checked with `cmp`), and the committed files are those
bytes. A different pyarrow writes a different `created_by` footer string and may reorder
encodings, so the specs assert rows, never bytes.

`types_lz4.parquet` and `types_lz4_raw.parquet` are `types_none.parquet` rewritten by parquet-hadoop (`RecodeParquet.java` in
this directory), because pyarrow cannot write the legacy `LZ4` codec: asked for `lz4` it may write `LZ4_RAW`. The two codecs
read through different libraries (`LZ4`: Hadoop's codec over lz4-java; `LZ4_RAW`: aircompressor), so the tool prints the codec
it found in the footer. From this directory, with the backend jar:

```bash
java -cp <backend jar> RecodeParquet.java types_none.parquet types_lz4.parquet LZ4          # footerCodec=[LZ4]
java -cp <backend jar> RecodeParquet.java types_none.parquet types_lz4_raw.parquet LZ4_RAW  # footerCodec=[LZ4_RAW]
```

Delete the `.*.crc` file Hadoop writes beside each output.

| File                                             | What it is                                                                                                                                                                                                                                                                                                                   |
| ------------------------------------------------ | ---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `types_{none,snappy,gzip,zstd}.parquet`          | one 3-row table of every value type, version 1 pages                                                                                                                                                                                                                                                                         |
| `types_brotli.parquet`                           | same table in brotli, which the reader does not support                                                                                                                                                                                                                                                                      |
| `v1_snappy.parquet`, `v2_snappy.parquet`         | same data (boolean and nested optional columns), data page v1 and v2                                                                                                                                                                                                                                                         |
| `delta.parquet`                                  | DELTA_BINARY_PACKED and DELTA_BYTE_ARRAY columns                                                                                                                                                                                                                                                                             |
| `truncated.parquet`                              | the first 60% of `types_snappy.parquet`                                                                                                                                                                                                                                                                                      |
| `enc_footer.parquet`, `enc_plain_footer.parquet` | modular encryption (AES_GCM_V1), encrypted footer (`PARE` magic) and plaintext footer with one encrypted column; the reader refuses both as unsupported                                                                                                                                                                      |
| `rows2000.parquet`                               | 2,000 rows, for the row cap                                                                                                                                                                                                                                                                                                  |
| `hostile_heap_string.parquet`                    | 13 KB, one string of 400 MiB: exhausts the child's heap                                                                                                                                                                                                                                                                      |
| `hostile_direct_snappy.parquet`                  | 3.4 MB (a 70 MiB snappy page is the smallest that passes the 64 MiB direct limit; snappy's best ratio is about 20x): exhausts the child's direct memory (at the production 256 MiB heap the heap runs out too; with the heap raised to 1 GiB only the direct limit can end it, which is what `ParquetHostileFileSpec` tests) |
| `hostile_forged_list_count.parquet`              | hand-forged footer whose schema list claims 1.5 billion elements                                                                                                                                                                                                                                                             |
| `hostile_deep_schema.parquet`                    | hand-forged footer whose schema nests 20,000 groups                                                                                                                                                                                                                                                                          |
