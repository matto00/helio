package com.helio.domain.connectors

import com.helio.services.sources.formats.{ObjectFormat, ObjectFormatLimits, ObjectFormatParser, ParquetChildProcess}
import com.helio.services.sources.formats.ObjectFormatLimits.Caps
import spray.json.JsValue

import scala.concurrent.{ExecutionContext, Future, blocking}

/** HEL-564 D2: everything about reading one object that is not vendor-specific, in this order: resolve the format (before any request), open,
 *  stat, refuse an object over `caps.maxBytes` unread, take the large-read permit, read bounded at `maxBytes` for the version the size check saw,
 *  and parse on a blocking section (a Parquet object blocks for seconds). It follows the caller contract of `ObjectFormatParser` (the connectors
 *  README, "Parsing object bytes").
 *
 *  `ended` is the caller's deadline check, asked again when the permit is granted and after the bytes arrive: a read that gets its permit after the
 *  deadline makes no media request. The permit is held until the read and parse return, whatever the caller stopped waiting for. */
object ObjectStorageRead {

  val BadSizeMessage: String = "The object's size could not be read from its metadata, so it was not read"

  /** What a client returns from `read` when the body went past the cap while streaming; the reader turns it into the format's own limit message. */
  val OverCap: String = "\u0000over-cap"

  /** Open and stat only: proves the credential, the permission and the object's existence, and reads no content. */
  def check(client: ObjectStoreClient, loc: ObjectLocation)(implicit ec: ExecutionContext): Future[Either[String, Unit]] =
    client.open(loc).flatMap {
      case Left(err)      => Future.successful(Left(err))
      case Right(session) => session.stat().map(_.map(_ => ()))
    }

  def read(
      client: ObjectStoreClient,
      loc: ObjectLocation,
      explicitFormat: Option[String],
      caps: Caps,
      gate: LargeReadGate,
      systemDefault: Long,
      ended: () => Boolean,
      timeoutMessage: String,
      parquetChild: ParquetChildProcess.Settings = ParquetChildProcess.Settings.Default
  )(implicit ec: ExecutionContext): Future[Either[String, Vector[JsValue]]] =
    ObjectFormat.resolve(explicitFormat, loc.key) match {
      case Left(err) => Future.successful(Left(err))
      case Right(format) =>
        client.open(loc).flatMap {
          case Left(err) => Future.successful(Left(err))
          case Right(session) =>
            session.stat().flatMap {
              case Left(err) => Future.successful(Left(err))
              case Right(stat) if stat.size > caps.maxBytes => Future.successful(Left(ObjectFormatLimits.message(format, caps)))
              case Right(stat) =>
                gate.withPermit(caps.maxBytes, systemDefault) {
                  if (ended()) Future.successful(Left(timeoutMessage))
                  else
                    session.read(stat, caps.maxBytes).flatMap {
                      case Left(OverCap) => Future.successful(Left(ObjectFormatLimits.message(format, caps)))
                      case Left(err)     => Future.successful(Left(err))
                      case Right(bytes)  =>
                        if (ended()) Future.successful(Left(timeoutMessage))
                        else Future(blocking(ObjectFormatParser.parse(bytes, format, caps, parquetChild)))
                    }
                }
            }
        }
    }
}
