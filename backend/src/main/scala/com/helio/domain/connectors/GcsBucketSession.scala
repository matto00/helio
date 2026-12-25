package com.helio.domain.connectors

import com.helio.domain.connectors.GuardedObjectFetch.Failure
import org.apache.pekko.http.scaladsl.model.headers.{Authorization, OAuth2BearerToken}
import spray.json._

import java.net.URI
import java.nio.charset.StandardCharsets
import scala.concurrent.duration._
import scala.concurrent.{ExecutionContext, Future}
import scala.util.Try

/** HEL-583 D3: a Cloud Storage bucket, listed and read with one bearer token: `GET b/{bucket}/o?prefix=...` (the JSON API's object list), then
 *  metadata and generation-pinned media GETs, all through [[GuardedObjectFetch]]. It issues GET requests and nothing else. */
private[connectors] final class GcsBucketSession(
    base: String,
    bucket: String,
    bearer: String,
    fetch: GuardedObjectFetch,
    timeLeft: () => FiniteDuration
)(implicit ec: ExecutionContext)
    extends ObjectBucketSession {

  import GcsBucketSession._
  import GcsObjectStoreClient.encode

  private val headers = List(Authorization(OAuth2BearerToken(bearer)))
  private def bounded: FiniteDuration = timeLeft().min(30.seconds).max(1.millis)

  private def objectUrl(key: String): String = s"${base}b/${encode(bucket)}/o/${encode(key)}"

  override def list(prefix: String, pageToken: Option[String]): Future[Either[ObjectFailure, ObjectPage]] = {
    val query = AwsSigV4.canonicalQuery(
      Seq("prefix" -> prefix, "maxResults" -> ObjectBucketSession.PageSize.toString, "fields" -> ListFields) ++ pageToken.map("pageToken" -> _)
    )
    val url = s"${base}b/${encode(bucket)}/o"
    // The query is sent exactly as encoded here: re-rendering would change what a `+` or a `%2B` means.
    val rawTarget = s"${URI.create(url).getRawPath}?$query"
    fetch.get(url, headers, ObjectBucketSession.PageMaxBytes, bounded, Some(rawTarget)).map {
      case Left(Failure.TooLarge) => Left(ObjectFailure.BadListing)
      case Left(f)                => Left(failure(f))
      case Right(bytes)           => parsePage(bytes)
    }
  }

  override def stat(ref: ObjectRef): Future[Either[ObjectFailure, Unit]] =
    fetch.get(s"${objectUrl(ref.key)}?fields=size,generation", headers, MetadataMaxBytes, bounded).map(_.map(_ => ()).left.map(pinnedFailure))

  override def read(ref: ObjectRef, maxBytes: Long): Future[Either[ObjectFailure, Array[Byte]]] =
    fetch.get(s"${objectUrl(ref.key)}?alt=media&generation=${encode(ref.version)}", headers, maxBytes, bounded).map(_.left.map(pinnedFailure))
}

private[connectors] object GcsBucketSession {

  // `timeCreated` is when this generation's content was written; `updated` also moves on a metadata change (HEL-587 D2).
  private val ListFields       = "nextPageToken,items(name,size,generation,contentEncoding,timeCreated)"
  private val MetadataMaxBytes = 4096L

  private def failure(f: Failure): ObjectFailure = f match {
    case Failure.TooLarge                          => ObjectFailure.OverCap
    case Failure.Status(404)                       => ObjectFailure.NotFound
    case Failure.Status(401) | Failure.Status(403) => ObjectFailure.Refused
    case Failure.Status(code)                      => ObjectFailure.Other(GcsObjectStoreClient.statusMessage(code))
    case Failure.Blocked                           => ObjectFailure.Other(GcsObjectStoreClient.BlockedMessage)
    case Failure.Unreachable                       => ObjectFailure.Other(GcsObjectStoreClient.UnreachableMessage)
  }

  /** A listed object that is gone, or whose precondition fails, has changed since the listing. */
  private def pinnedFailure(f: Failure): ObjectFailure = f match {
    case Failure.Status(404) | Failure.Status(412) => ObjectFailure.Changed
    case other                                     => failure(other)
  }

  /** `items` (absent on an empty page) each with a `name`, a `size` and a `generation` as strings of digits, and an optional `contentEncoding`;
   *  anything else is not a listing. */
  def parsePage(bytes: Array[Byte]): Either[ObjectFailure, ObjectPage] =
    Try(new String(bytes, StandardCharsets.UTF_8).parseJson).toOption.collect { case o: JsObject => o }.flatMap { page =>
      val items: Option[Vector[JsValue]] = page.fields.get("items") match {
        case None              => Some(Vector.empty)
        case Some(JsArray(es)) => Some(es).filter(_.size <= ObjectBucketSession.PageSize)
        case Some(_)           => None
      }
      val token: Option[Option[String]] = page.fields.get("nextPageToken") match {
        case None              => Some(None)
        case Some(JsString(t)) => Some(t).filter(ObjectBucketSession.validToken).map(Some(_))
        case Some(_)           => None
      }
      for {
        entries <- items
        next    <- token
        refs     = entries.flatMap(ref)
        if refs.size == entries.size
      } yield ObjectPage(refs, next)
    }.toRight(ObjectFailure.BadListing)

  private def ref(value: JsValue): Option[ObjectRef] = value match {
    case o: JsObject =>
      for {
        name       <- o.fields.get("name").collect { case JsString(n) => n }
        size       <- o.fields.get("size").collect { case JsString(s) if s.matches("[0-9]{1,18}") => s.toLong }
        generation <- o.fields.get("generation").collect { case JsString(g) if g.matches("[0-9]{1,30}") => g }
      } yield {
        // Cloud Storage may decompress an object that declares an encoding, so its content can be longer than its listed size.
        val encoded = o.fields.get("contentEncoding").exists { case JsString(e) => e.nonEmpty; case _ => true }
        val written = o.fields.get("timeCreated").collect { case JsString(t) => t }.flatMap(ObjectRef.writeTime)
        ObjectRef(name, size, generation, if (encoded) ObjectRef.UnknownBound else size, written)
      }
    case _ => None
  }
}
