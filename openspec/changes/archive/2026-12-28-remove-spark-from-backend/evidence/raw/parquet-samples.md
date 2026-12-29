| sample | image before | image after | child exit b/a | decoded JSON bytes | JSON |
| --- | --- | --- | --- | --- | --- |
| delta | rows=5 | rows=5 | 0/0 | 116 | identical |
| enc_footer | error=The Parquet object uses a Parquet feature that is not supported (for example a codec such as brotli, or encryption) | error=The Parquet object uses a Parquet feature that is not supported (for example a codec such as brotli, or encryption) | 12/12 | 0 | identical |
| rows2000 | rows=2000 | rows=2000 | 0/0 | 20891 | identical |
| types_brotli | error=The Parquet object uses a Parquet feature that is not supported (for example a codec such as brotli, or encryption) | error=The Parquet object uses a Parquet feature that is not supported (for example a codec such as brotli, or encryption) | 12/12 | 1 | identical |
| types_gzip | rows=3 | rows=3 | 0/0 | 709 | identical |
| types_lz4 | rows=3 | rows=3 | 0/0 | 709 | identical |
| types_lz4_raw | rows=3 | rows=3 | 0/0 | 709 | identical |
| types_none | rows=3 | rows=3 | 0/0 | 709 | identical |
| types_snappy | rows=3 | rows=3 | 0/0 | 709 | identical |
| types_zstd | rows=3 | rows=3 | 0/0 | 709 | identical |
| v1_snappy | rows=4 | rows=4 | 0/0 | 214 | identical |
| v2_snappy | rows=4 | rows=4 | 0/0 | 214 | identical |
| LZ4-500rows | rows=500 | rows=500 | 0/0 | 12891 | identical |
| LZ4_RAW-500rows | rows=500 | rows=500 | 0/0 | 12891 | identical |
