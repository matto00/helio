package com.helio.domain.connectors

import com.helio.domain.connectors.GuardedObjectFetch.{Failure, HeadResult}
import org.apache.pekko.http.scaladsl.model.HttpHeader
import org.apache.pekko.http.scaladsl.model.Uri
import org.apache.pekko.http.scaladsl.model.headers.RawHeader

import java.time.Instant
import java.util.Locale
import scala.concurrent.duration._
import scala.concurrent.{ExecutionContext, Future}
import scala.util.Try

/** Where one request goes and what it signs: the `url` (for the egress guard and the connection), the `rawPath` (the request target, byte for byte,
 *  and the signed canonical URI) and the `host` header value (the signed `host`). */
final case class S3Target(url: String, rawPath: String, host: String)

/** HEL-568 D5 and D7: the S3 client of the object-storage seam. Signed `HEAD` (the size and the ETag, in response headers) and signed `GET` (the bytes,
 *  `If-Match` the ETag the size check saw), through [[GuardedObjectFetch]] (the egress guard, the pinned address, the capped streaming read). It issues
 *  those two requests and nothing else. There is no AWS SDK: nothing here consults a credential provider, a chain, a file or a metadata endpoint. The
 *  only key is the one `keySource` yields for THIS source.
 *
 *  `base` is the path-style endpoint (`https://host[:port]`; a test supplies a loopback stub); without it the AWS regional endpoint is built from the
 *  region (virtual-hosted for a dotless bucket, path-style for a dotted one). One key load serves both requests of a read. `timeLeft` bounds each
 *  request by what is left of the read's deadline; `clock` is injected so a spec can fix the signing time. */
final class S3ObjectStoreClient(
    base: Option[String],
    region: String,
    fetch: GuardedObjectFetch,
    keySource: () => Future[Either[String, S3AccessKey]],
    timeLeft: () => FiniteDuration,
    clock: () => Instant
)(implicit ec: ExecutionContext)
    extends ObjectStoreClient {

  import S3ObjectStoreClient._

  override def open(loc: ObjectLocation): Future[Either[String, ObjectStoreSession]] =
    keySource().map {
      case Left(err) => Left(err)
      case Right(key) =>
        val built = base match {
          case Some(b) => pathStyle(b, loc.bucket, loc.key)
          case None    => target(loc.bucket, loc.key, region, None)
        }
        built.map(t => new Session(t, key): ObjectStoreSession)
    }

  override def openBucket(bucket: String): Future[Either[String, ObjectBucketSession]] =
    keySource().map {
      case Left(err) => Left(err)
      case Right(key) =>
        val built = base match {
          case Some(b) => bucketPathStyle(b, bucket)
          case None    => Right(bucketTarget(bucket, region))
        }
        val objectTarget = (k: String) => base.fold(target(bucket, k, region, None))(pathStyle(_, bucket, k))
        built.map { t =>
          val sign = (method: String, uri: String, query: String) => signedHeaders(method, t.host, uri, query, key)
          new S3BucketSession(t, objectTarget, sign, fetch, timeLeft): ObjectBucketSession
        }
    }

  /** The three signed headers every request carries; `Host` is Pekko's own (the same value as `host`). */
  private def signedHeaders(method: String, host: String, canonicalUri: String, canonicalQuery: String, key: S3AccessKey): List[HttpHeader] = {
    val now = clock()
    val date = AwsSigV4.amzDate(now)
    val signed = AwsSigV4.sign(
      method = method,
      canonicalUri = canonicalUri,
      canonicalQuery = canonicalQuery,
      headers = Vector("host" -> host, "x-amz-content-sha256" -> AwsSigV4.EmptyPayloadHash, "x-amz-date" -> date),
      signedHeaders = Vector("host", "x-amz-content-sha256", "x-amz-date"),
      payloadHash = AwsSigV4.EmptyPayloadHash,
      region = region,
      service = "s3",
      time = now,
      key = key
    )
    List(RawHeader("x-amz-content-sha256", AwsSigV4.EmptyPayloadHash), RawHeader("x-amz-date", date), RawHeader("Authorization", signed.authorization))
  }

  private final class Session(t: S3Target, key: S3AccessKey) extends ObjectStoreSession {
    private def bounded: FiniteDuration = timeLeft().min(30.seconds).max(1.millis)

    private def signedHeaders(method: String): List[HttpHeader] = S3ObjectStoreClient.this.signedHeaders(method, t.host, t.rawPath, "", key)

    override def stat(): Future[Either[String, ObjectStat]] =
      fetch.head(t.url, Some(t.rawPath), signedHeaders("HEAD"), bounded).map {
        case Left(f)                                          => Left(message(f))
        case Right(HeadResult(Some(size), Some(objectEtag))) => Right(ObjectStat(size, objectEtag))
        case Right(_)                                         => Left(EmptyOrUnsizedMessage)
      }

    override def read(stat: ObjectStat, maxBytes: Long): Future[Either[String, Array[Byte]]] =
      fetch.get(t.url, RawHeader("If-Match", stat.version) :: signedHeaders("GET"), maxBytes, bounded, Some(t.rawPath)).map {
        case Left(Failure.TooLarge)    => Left(ObjectStorageRead.OverCap)
        case Left(Failure.Status(412)) => Left(ChangedMessage)
        case Left(f)                   => Left(message(f))
        case Right(bytes)              => Right(bytes)
      }
  }
}

object S3ObjectStoreClient {

  val NotFoundMessage: String         = "The object was not found: check the bucket name and the object path"
  val ForbiddenMessage: String        = "S3 refused access to this object: check the access key's permission to read it, and the secret and the region"
  val RedirectMessage: String         = "S3 answered with a redirect: check the bucket's region"
  val BadRequestMessage: String       = "S3 refused the request: check the region and bucket"
  val UnreachableMessage: String      = "Amazon S3 could not be reached"
  val BlockedMessage: String          = "The S3 endpoint is not allowed"
  val ChangedMessage: String          = "The object changed while it was read; try again"
  val EmptyOrUnsizedMessage: String   = "The object is empty or its size could not be read"
  val BadEndpointMessage: String      = "The endpoint must be an https URL with a host and nothing else"
  def statusMessage(code: Int): String = s"S3 returned an error (HTTP $code)"

  private def message(f: Failure): String = f match {
    case Failure.TooLarge                          => EmptyOrUnsizedMessage
    case Failure.Status(404)                       => NotFoundMessage
    case Failure.Status(401) | Failure.Status(403) => ForbiddenMessage
    case Failure.Status(400)                       => BadRequestMessage
    case Failure.Status(code) if code >= 300 && code < 400 => RedirectMessage
    case Failure.Status(code)                      => statusMessage(code)
    case Failure.Blocked                           => BlockedMessage
    case Failure.Unreachable                       => UnreachableMessage
  }

  /** The URL, request target and signed host for one object. No endpoint: the AWS regional endpoint (`{bucket}.s3.{region}.amazonaws.com`, or
   *  path-style `s3.{region}.amazonaws.com/{bucket}/{key}` when the bucket has a `.`, which a wildcard certificate does not cover). With an endpoint:
   *  always path-style, and the endpoint must be https. */
  def target(bucket: String, key: String, region: String, endpoint: Option[String]): Either[String, S3Target] =
    endpoint match {
      case Some(e) => authority(e, requireHttps = true).flatMap { case (scheme, host) => pathTarget(scheme, host, bucket, key) }
      case None if bucket.contains('.') => pathTarget("https", s"s3.$region.amazonaws.com", bucket, key)
      case None =>
        val host = s"$bucket.s3.$region.amazonaws.com"
        val path = AwsSigV4.encodePath("/" + key)
        Right(S3Target(s"https://$host$path", path, host))
    }

  /** HEL-583: the target of a bucket itself (its listing) on the AWS regional endpoint: the virtual host's root, or `/{bucket}` when dotted. */
  private[connectors] def bucketTarget(bucket: String, region: String): S3Target = {
    val (host, path) =
      if (bucket.contains('.')) (s"s3.$region.amazonaws.com", AwsSigV4.encodePath(s"/$bucket")) else (s"$bucket.s3.$region.amazonaws.com", "/")
    S3Target(s"https://$host$path", path, host)
  }

  /** [[bucketTarget]] of an endpoint, path-style. */
  private[connectors] def bucketPathStyle(endpoint: String, bucket: String): Either[String, S3Target] =
    authority(endpoint, requireHttps = false).map { case (scheme, host) =>
      val path = AwsSigV4.encodePath(s"/$bucket")
      S3Target(s"$scheme://$host$path", path, host)
    }

  /** The path-style target of an endpoint taken as given (a stored, already validated endpoint, or a test's loopback stub). */
  private[connectors] def pathStyle(endpoint: String, bucket: String, key: String): Either[String, S3Target] =
    authority(endpoint, requireHttps = false).flatMap { case (scheme, host) => pathTarget(scheme, host, bucket, key) }

  private def pathTarget(scheme: String, host: String, bucket: String, key: String): Either[String, S3Target] = {
    val path = AwsSigV4.encodePath(s"/$bucket/$key")
    Right(S3Target(s"$scheme://$host$path", path, host))
  }

  /** The scheme and the `host[:port]` Pekko will send for `endpoint`: its host lowercased, a default port dropped. Nothing but scheme and authority
   *  is accepted (no user info, no path other than `/`, no query, no fragment). */
  private[connectors] def authority(endpoint: String, requireHttps: Boolean): Either[String, (String, String)] =
    Try(Uri(endpoint)).toOption.filter { u =>
      u.scheme.nonEmpty && (u.scheme == "https" || (!requireHttps && u.scheme == "http")) && !u.authority.isEmpty && u.authority.userinfo.isEmpty &&
      (u.path.isEmpty || u.path.toString == "/") && u.rawQueryString.isEmpty && u.fragment.isEmpty
    }.map { u =>
      val defaultPort = if (u.scheme == "https") 443 else 80
      val name        = u.authority.host.address.toLowerCase(Locale.ROOT)
      val host        = if (u.authority.host.isIPv6) s"[$name]" else name
      val port        = u.authority.port
      (u.scheme, if (port == 0 || port == defaultPort) host else s"$host:$port")
    }.toRight(BadEndpointMessage)
}
