package com.helio.domain.connectors

import com.helio.domain.connectors.GuardedObjectFetch.{Failure, HeadResult}
import org.apache.pekko.http.scaladsl.model.HttpHeader
import org.apache.pekko.http.scaladsl.model.headers.RawHeader

import scala.concurrent.duration._
import scala.concurrent.{ExecutionContext, Future}

/** HEL-583 D3: an S3 bucket, listed (`ListObjectsV2`) and read with one access key: signed GETs (and the HEAD of a connection test), through
 *  [[GuardedObjectFetch]]. It never puts, copies, deletes or tags.
 *
 *  `bucketTarget` is the request target of the bucket itself, `objectTarget` of one key; `sign` yields the signed headers of a request from its
 *  method, canonical URI and canonical query, the same query that goes on the wire. */
private[connectors] final class S3BucketSession(
    bucketTarget: S3Target,
    objectTarget: String => Either[String, S3Target],
    sign: (String, String, String) => List[HttpHeader],
    fetch: GuardedObjectFetch,
    timeLeft: () => FiniteDuration
)(implicit ec: ExecutionContext)
    extends ObjectBucketSession {

  import S3BucketSession._

  private def bounded: FiniteDuration = timeLeft().min(30.seconds).max(1.millis)

  override def list(prefix: String, pageToken: Option[String]): Future[Either[ObjectFailure, ObjectPage]] = {
    val query = AwsSigV4.canonicalQuery(
      Seq("list-type" -> "2", "max-keys" -> ObjectBucketSession.PageSize.toString, "prefix" -> prefix) ++ pageToken.map("continuation-token" -> _)
    )
    val headers = sign("GET", bucketTarget.rawPath, query)
    fetch.get(bucketTarget.url, headers, ObjectBucketSession.PageMaxBytes, bounded, Some(s"${bucketTarget.rawPath}?$query")).map {
      case Left(Failure.TooLarge) => Left(ObjectFailure.BadListing)
      case Left(f)                => Left(failure(f))
      case Right(bytes)           => S3ListingXml.parse(bytes)
    }
  }

  override def stat(ref: ObjectRef): Future[Either[ObjectFailure, Unit]] =
    at(ref.key) { t =>
      fetch.head(t.url, Some(t.rawPath), sign("HEAD", t.rawPath, ""), bounded).map {
        case Left(f)                    => Left(pinnedFailure(f))
        case Right(HeadResult(_, _))    => Right(())
      }
    }

  override def read(ref: ObjectRef, maxBytes: Long): Future[Either[ObjectFailure, Array[Byte]]] =
    at(ref.key) { t =>
      fetch.get(t.url, RawHeader("If-Match", ref.version) :: sign("GET", t.rawPath, ""), maxBytes, bounded, Some(t.rawPath)).map(_.left.map(pinnedFailure))
    }

  private def at[A](key: String)(request: S3Target => Future[Either[ObjectFailure, A]]): Future[Either[ObjectFailure, A]] =
    objectTarget(key).fold(err => Future.successful(Left(ObjectFailure.Other(err))), request)
}

private[connectors] object S3BucketSession {

  private def failure(f: Failure): ObjectFailure = f match {
    case Failure.TooLarge                          => ObjectFailure.OverCap
    case Failure.Status(404)                       => ObjectFailure.NotFound
    case Failure.Status(401) | Failure.Status(403) => ObjectFailure.Refused
    case Failure.Status(400)                       => ObjectFailure.Other(S3ObjectStoreClient.BadRequestMessage)
    case Failure.Status(code) if code >= 300 && code < 400 => ObjectFailure.Other(S3ObjectStoreClient.RedirectMessage)
    case Failure.Status(code)                      => ObjectFailure.Other(S3ObjectStoreClient.statusMessage(code))
    case Failure.Blocked                           => ObjectFailure.Other(S3ObjectStoreClient.BlockedMessage)
    case Failure.Unreachable                       => ObjectFailure.Other(S3ObjectStoreClient.UnreachableMessage)
  }

  private def pinnedFailure(f: Failure): ObjectFailure = f match {
    case Failure.Status(404) | Failure.Status(412) => ObjectFailure.Changed
    case other                                     => failure(other)
  }
}
