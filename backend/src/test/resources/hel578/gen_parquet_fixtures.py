#!/usr/bin/env python3
"""HEL-578: writes every Parquet fixture the object-format specs read. See README.md for the exact command.

usage: gen_parquet_fixtures.py <outdir>
"""
import datetime as dt
import decimal
import struct
import sys

import pyarrow as pa
import pyarrow.parquet as pq

out = sys.argv[1]

UTC = dt.timezone.utc


def types_table():
    return pa.table({
        "name": pa.array(["alice", None, "dée"], pa.string()),
        "id": pa.array([1, 2, 3], pa.int64()),
        "small": pa.array([10, None, 30], pa.int32()),
        "score": pa.array([1.5, None, 3.25], pa.float64()),
        "ratio": pa.array([0.5, 0.25, None], pa.float32()),
        "active": pa.array([True, False, None], pa.bool_()),
        "d": pa.array([dt.date(2026, 1, 2), None, dt.date(1999, 12, 31)], pa.date32()),
        "ts_utc": pa.array([dt.datetime(2026, 1, 2, 3, 4, 5, 123000, tzinfo=UTC), None,
                            dt.datetime(2020, 2, 29, tzinfo=UTC)], pa.timestamp("ms", tz="UTC")),
        "ts_local": pa.array([dt.datetime(2026, 1, 2, 3, 4, 5, 123456), None, dt.datetime(2020, 2, 29)],
                             pa.timestamp("us")),
        "price": pa.array([decimal.Decimal("12.50"), None, decimal.Decimal("3.05")], pa.decimal128(10, 2)),
        "raw": pa.array([b"\x00\x01", None, b"hi"], pa.binary()),
        "tags": pa.array([["a", "b"], [], None], pa.list_(pa.string())),
        "attrs": pa.array([[("k", 1)], [], None], pa.map_(pa.string(), pa.int32())),
        "addr": pa.array([{"city": "X", "zip": 1}, None, {"city": "Z", "zip": None}],
                         pa.struct([("city", pa.string()), ("zip", pa.int32())])),
        "weird": pa.array([float("nan"), float("inf"), 1.0], pa.float64()),
    })


def v2_table():
    return pa.table({
        "id": pa.array([1, 2, 3, 4], pa.int64()),
        "flag": pa.array([True, None, False, True], pa.bool_()),
        "note": pa.array(["x", "y", None, "z"], pa.string()),
        "nested": pa.array([{"a": {"b": 1}}, {"a": None}, None, {"a": {"b": None}}],
                           pa.struct([("a", pa.struct([("b", pa.int32())]))])),
    })


def delta_table():
    return pa.table({
        "n": pa.array([100, 101, 103, 106, 110], pa.int64()),
        "s": pa.array(["alpha", "alphabet", "alpine", "beta", "betamax"], pa.string()),
    })


# --- hand-forged footers (a valid pyarrow writer cannot produce these) ----------------------------------------

def varint(n):
    b = bytearray()
    while True:
        if n < 0x80:
            b.append(n)
            return bytes(b)
        b.append((n & 0x7F) | 0x80)
        n >>= 7


def zigzag(n):
    return varint((n << 1) ^ (n >> 63))


def field(delta, ttype):
    return bytes([(delta << 4) | ttype])


I32, I64, BINARY, LIST, STRUCT = 5, 6, 8, 9, 12


def schema_element(name, num_children=None, repetition=None, ptype=None):
    e = bytearray()
    last = 0
    if ptype is not None:
        e += field(1 - last, I32) + zigzag(ptype); last = 1
    if repetition is not None:
        e += field(3 - last, I32) + zigzag(repetition); last = 3
    e += field(4 - last, BINARY) + varint(len(name)) + name.encode(); last = 4
    if num_children is not None:
        e += field(5 - last, I32) + zigzag(num_children); last = 5
    return bytes(e) + b"\x00"


def file_metadata(schema_elements, declared_count=None):
    n = len(schema_elements) if declared_count is None else declared_count
    m = bytearray()
    m += field(1, I32) + zigzag(1)
    m += field(1, LIST) + (bytes([(n << 4) | STRUCT]) if n < 15 else bytes([0xF0 | STRUCT]) + varint(n))
    for e in schema_elements:
        m += e
    return bytes(m)


def wrap(footer):
    return b"PAR1" + footer + struct.pack("<I", len(footer)) + b"PAR1"


def deep_schema(depth):
    els = [schema_element("schema", num_children=1)]
    for _ in range(depth):
        els.append(schema_element("g", num_children=1, repetition=1))
    els.append(schema_element("v", repetition=1, ptype=1))
    body = file_metadata(els)
    # num_rows (field 3 i64) = 0 and an empty row group list (field 4), then stop
    body += field(1, I64) + zigzag(0) + field(1, LIST) + bytes([STRUCT]) + b"\x00"
    return wrap(body)


def forged_list_count():
    # the schema list header claims 1,500,000,000 elements and then supplies one
    body = file_metadata([schema_element("schema", num_children=1)], declared_count=1500000000)
    body += b"\x00"
    return wrap(body)


def encrypted_files():
    """Modular encryption with a throwaway in-process "KMS" (keys are random per run, so these two files are NOT
    byte-reproducible: regenerate and the specs, which only look at the exit code and message, still pass)."""
    import base64
    import pyarrow.parquet.encryption as pe

    class Kms(pe.KmsClient):
        def __init__(self, cfg):
            pe.KmsClient.__init__(self)

        def wrap_key(self, key_bytes, master_key_identifier):
            return base64.b64encode(key_bytes)

        def unwrap_key(self, wrapped, master_key_identifier):
            return base64.b64decode(wrapped)

    factory = pe.CryptoFactory(lambda cfg: Kms(cfg))
    t = pa.table({"a": [1, 2, 3], "b": ["x", "y", "z"]})
    for name, plaintext_footer in (("enc_footer", False), ("enc_plain_footer", True)):
        cfg = pe.EncryptionConfiguration(footer_key="k1", column_keys={"k2": ["a"]}, plaintext_footer=plaintext_footer,
                                         encryption_algorithm="AES_GCM_V1", cache_lifetime=None, data_key_length_bits=128)
        props = factory.file_encryption_properties(pe.KmsConnectionConfig(), cfg)
        with pq.ParquetWriter(f"{out}/{name}.parquet", t.schema, encryption_properties=props) as w:
            w.write_table(t)


def main():
    encrypted_files()
    t = types_table()
    for codec in ("none", "snappy", "gzip", "zstd"):
        pq.write_table(t, f"{out}/types_{codec}.parquet", compression=codec)
    pq.write_table(t, f"{out}/types_brotli.parquet", compression="brotli")
    pq.write_table(v2_table(), f"{out}/v2_snappy.parquet", compression="snappy", data_page_version="2.0")
    pq.write_table(v2_table(), f"{out}/v1_snappy.parquet", compression="snappy", data_page_version="1.0")
    pq.write_table(delta_table(), f"{out}/delta.parquet", compression="snappy", use_dictionary=False,
                   column_encoding={"n": "DELTA_BINARY_PACKED", "s": "DELTA_BYTE_ARRAY"})
    with open(f"{out}/types_snappy.parquet", "rb") as f:
        data = f.read()
    with open(f"{out}/truncated.parquet", "wb") as f:
        f.write(data[: len(data) * 6 // 10])
    # hostile: a small file that asks the decoder for 400 MiB of heap
    pq.write_table(pa.table({"s": ["a" * (400 * 1024 * 1024)]}), f"{out}/hostile_heap_string.parquet",
                   compression="zstd", use_dictionary=False, write_statistics=False)
    # hostile: a snappy page of 70 MiB, over the child's 64 MiB direct-memory limit but inside its 256 MiB heap
    pq.write_table(pa.table({"s": ["a" * (70 * 1024 * 1024)]}), f"{out}/hostile_direct_snappy.parquet",
                   compression="snappy", use_dictionary=False, write_statistics=False)
    with open(f"{out}/hostile_forged_list_count.parquet", "wb") as f:
        f.write(forged_list_count())
    with open(f"{out}/hostile_deep_schema.parquet", "wb") as f:
        f.write(deep_schema(20000))
    # many rows in a small file: exercises the row cap
    pq.write_table(pa.table({"i": pa.array(range(2000), pa.int32())}), f"{out}/rows2000.parquet",
                   compression="snappy")


main()
