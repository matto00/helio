package com.helio.domain.connectors

import scala.concurrent.Future

/** HEL-583 D3: the listing half of the object-storage seam, what a prefix or glob source needs from a vendor. One key load and one token exchange
 *  serve the whole read. */

/** One listed object. `version` pins its read (a GCS generation, an S3 ETag); `readBound` is the most bytes its content can be: the listed size, or
 *  [[ObjectRef.UnknownBound]] where the store may decompress it on the way (GCS with a `contentEncoding`). */
final case class ObjectRef(key: String, size: Long, version: String, readBound: Long)

object ObjectRef {
  val UnknownBound: Long = Long.MaxValue
}

/** One page of a listing, in the store's own order. */
final case class ObjectPage(refs: Vector[ObjectRef], nextToken: Option[String])

/** Why a list, stat or pinned read failed, so the provider-neutral layer can say what it means for a prefix source. */
sealed trait ObjectFailure

object ObjectFailure {
  case object Refused extends ObjectFailure
  case object NotFound extends ObjectFailure
  /** The pinned version is no longer what the store holds. */
  case object Changed extends ObjectFailure
  /** The content went past the cap while streaming. */
  case object OverCap extends ObjectFailure
  /** A listing that could not be read as one (too large, malformed, truncated without a token). */
  case object BadListing extends ObjectFailure
  /** Anything else, with the vendor's curated, input-free message (the same as a single-object read's). */
  final case class Other(message: String) extends ObjectFailure
}

trait ObjectBucketSession {

  /** One page of at most [[ObjectBucketSession.PageSize]] objects whose keys start with `prefix`. */
  def list(prefix: String, pageToken: Option[String]): Future[Either[ObjectFailure, ObjectPage]]

  /** The object's metadata only: proves the key may read it. */
  def stat(ref: ObjectRef): Future[Either[ObjectFailure, Unit]]

  /** The content of exactly `ref.version`, under a hard cap of `maxBytes`. */
  def read(ref: ObjectRef, maxBytes: Long): Future[Either[ObjectFailure, Array[Byte]]]
}

object ObjectBucketSession {
  val PageSize: Int = 1000
  /** A page body: 1,000 entries of the longest keys are well under this. */
  val PageMaxBytes: Long = 4L * 1024L * 1024L

  private val MaxTokenChars = 4096

  /** A continuation token as a store may send one: non-empty, bounded, no control characters. */
  def validToken(token: String): Boolean = token.nonEmpty && token.length <= MaxTokenChars && token.forall(_ >= ' ')
}
