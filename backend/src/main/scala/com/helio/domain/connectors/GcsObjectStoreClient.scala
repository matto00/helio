package com.helio.domain.connectors

import com.helio.domain.connectors.GuardedObjectFetch.Failure
import org.apache.pekko.http.scaladsl.model.headers.{Authorization, OAuth2BearerToken}
import spray.json._

import java.nio.charset.StandardCharsets
import scala.concurrent.duration._
import scala.concurrent.{ExecutionContext, Future}
import scala.util.Try

/** HEL-564 D3: the Cloud Storage client of the object-storage seam, over the JSON API (metadata `GET .../o/{key}?fields=size,generation`, media
 *  `GET .../o/{key}?alt=media&generation={g}`), through [[GuardedObjectFetch]] (the egress guard, pinned address, capped streaming read). It issues
 *  GET requests and nothing else. It is deliberately NOT the `google-cloud-storage` SDK: that client falls back to ambient credentials and sits outside
 *  the egress guard.
 *
 *  `keySource` yields the key the user stored for THIS source and `token` exchanges it; neither falls back to any other identity. One key load and
 *  one token exchange serve both requests of a read. `timeLeft` bounds each request by what is left of the read's deadline. */
final class GcsObjectStoreClient(
    base: String,
    fetch: GuardedObjectFetch,
    keySource: () => Future[Either[String, ServiceAccountKey]],
    token: ServiceAccountKey => Future[Either[String, String]],
    timeLeft: () => FiniteDuration
)(implicit ec: ExecutionContext)
    extends ObjectStoreClient {

  import GcsObjectStoreClient._

  override def open(loc: ObjectLocation): Future[Either[String, ObjectStoreSession]] =
    withToken(t => new Session(loc, t): ObjectStoreSession)

  override def openBucket(bucket: String): Future[Either[String, ObjectBucketSession]] =
    withToken(t => new GcsBucketSession(base, bucket, t, fetch, timeLeft): ObjectBucketSession)

  private def withToken[A](session: String => A): Future[Either[String, A]] =
    keySource().flatMap {
      case Left(err)  => Future.successful(Left(err))
      case Right(key) => token(key).map(_.map(session))
    }

  private final class Session(loc: ObjectLocation, bearer: String) extends ObjectStoreSession {
    private val objectUrl = s"${base}b/${encode(loc.bucket)}/o/${encode(loc.key)}"
    private val headers   = List(Authorization(OAuth2BearerToken(bearer)))
    private def bounded: FiniteDuration = timeLeft().min(30.seconds).max(1.millis)

    override def stat(): Future[Either[String, ObjectStat]] =
      fetch.get(s"$objectUrl?fields=size,generation", headers, MetadataMaxBytes, bounded).map {
        case Left(Failure.TooLarge) => Left(ObjectStorageRead.BadSizeMessage)
        case Left(f)                => Left(message(f))
        case Right(bytes)           => parseStat(bytes)
      }

    override def read(stat: ObjectStat, maxBytes: Long): Future[Either[String, Array[Byte]]] =
      fetch.get(s"$objectUrl?alt=media&generation=${encode(stat.version)}", headers, maxBytes, bounded).map(_.left.map(message))
  }
}

object GcsObjectStoreClient {

  val NotFoundMessage: String   = "The object was not found: check the bucket name and the object path"
  val ForbiddenMessage: String  = "Cloud Storage refused access to this object: grant the service account permission to read it"
  val UnreachableMessage: String = "Cloud Storage could not be reached"
  val BlockedMessage: String    = "The Cloud Storage endpoint is not allowed"
  def statusMessage(code: Int): String = s"Cloud Storage returned an error (HTTP $code)"

  /** A metadata reply is a few dozen bytes; anything near this is not one. */
  private val MetadataMaxBytes = 4096L

  /** Percent-encodes every byte of `s` (UTF-8) outside RFC 3986 unreserved, so a `/` in an object key is `%2F` and a space `%20`. */
  def encode(s: String): String = {
    val out = new StringBuilder
    s.getBytes(StandardCharsets.UTF_8).foreach { b =>
      val c = b & 0xff
      if ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '-' || c == '.' || c == '_' || c == '~') out.append(c.toChar)
      else out.append('%').append(f"$c%02X")
    }
    out.toString
  }

  private def message(f: Failure): String = f match {
    case Failure.TooLarge                          => ObjectStorageRead.OverCap
    case Failure.Status(404)                       => NotFoundMessage
    case Failure.Status(401) | Failure.Status(403) => ForbiddenMessage
    case Failure.Status(code)                      => statusMessage(code)
    case Failure.Blocked                           => BlockedMessage
    case Failure.Unreachable                       => UnreachableMessage
  }

  /** `size` is a JSON STRING of a non-negative integer, `generation` a JSON string of digits: both strict; anything else is a refusal, never "read anyway". */
  private[connectors] def parseStat(bytes: Array[Byte]): Either[String, ObjectStat] =
    Try(new String(bytes, StandardCharsets.UTF_8).parseJson).toOption.collect { case o: JsObject => o }.flatMap { o =>
      for {
        size       <- o.fields.get("size").collect { case JsString(s) if s.matches("[0-9]{1,18}") => s.toLong }
        generation <- o.fields.get("generation").collect { case JsString(g) if g.matches("[0-9]{1,30}") => g }
      } yield ObjectStat(size, generation)
    }.toRight(ObjectStorageRead.BadSizeMessage)
}
