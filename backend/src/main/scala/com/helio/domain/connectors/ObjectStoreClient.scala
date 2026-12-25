package com.helio.domain.connectors

import scala.concurrent.Future

/** HEL-564 D2: the vendor seam of an object-storage source. A client (GCS today, S3 later) knows how to authenticate and how to ask one vendor for an
 *  object's size and bytes; everything that is not vendor-specific (format, size cap, read permit, parse) is [[ObjectStorageRead]]. S3 adds a client
 *  and a config, and reuses the reader, the credential plumbing and the flag pattern.
 *
 *  Every `Left` is a curated, input-free message: no key, token, URL or upstream body. */
final case class ObjectLocation(bucket: String, key: String)

/** `size` in bytes; `version` pins the media read to the exact object the size check saw (a GCS generation, later an S3 ETag). */
final case class ObjectStat(size: Long, version: String)

/** An authenticated handle on one read: opened once (one key decrypt, one token exchange), so `stat` and `read` share that credential. */
trait ObjectStoreSession {

  /** The object's size and version, from its metadata only (no content). A size that is missing or not a plain non-negative number is a `Left`. */
  def stat(): Future[Either[String, ObjectStat]]

  /** The object's bytes for exactly `stat.version`, read under a hard cap of `maxBytes`: a body that turns out larger fails while streaming. */
  def read(stat: ObjectStat, maxBytes: Long): Future[Either[String, Array[Byte]]]
}

trait ObjectStoreClient {

  /** Authenticates for `loc`. A missing, undecryptable or malformed credential is a `Left` and no request to the vendor has been made. */
  def open(loc: ObjectLocation): Future[Either[String, ObjectStoreSession]]

  /** HEL-583: as [[open]], for a source that lists `bucket` and reads several of its objects. */
  def openBucket(bucket: String): Future[Either[String, ObjectBucketSession]]
}
