package com.helio.domain.connectors

import com.helio.services.sources.formats.{ObjectFormat, ObjectFormatLimits}
import com.helio.services.sources.formats.ObjectFormatLimits.Caps

import java.nio.charset.StandardCharsets
import java.util.Arrays
import scala.collection.mutable
import scala.concurrent.{ExecutionContext, Future}

/** One object to read: its place among the selected objects (1-based, name order) and its format. */
final case class SelectedObject(position: Int, ref: ObjectRef, format: ObjectFormat)

/** The objects one read covers, in name order; `leftOut` = a bound (count, bytes or listing) may have left matching objects out. */
final case class Selection(objects: Vector[SelectedObject], leftOut: Boolean)

/** HEL-583 D4: from a bucket listing to the objects a read covers. Provider-neutral, and the one place a later selection mode (HEL-587) would
 *  change.
 *
 *  Keys ending in `/` and zero-byte objects are skipped. The listed keys must be strictly ascending in UTF-8 byte order, across pages too: that is
 *  what makes "the first N by name" true without holding every name, and lets the listing stop early. Every selected object is checked (format,
 *  size, name) before any content is read. */
object ObjectSelection {

  private final case class Matched(refs: Vector[ObjectRef], listBoundHit: Boolean)

  private def compareKeys(a: String, b: String): Int =
    Arrays.compareUnsigned(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8))

  /** The first `want` matching objects in name order, from at most [[MultiObjectMessages.MaxListPages]] pages. */
  private def matching(
      session: ObjectBucketSession,
      matcher: ObjectMatcher,
      want: Int,
      listRefused: String,
      ended: () => Boolean,
      timeoutMessage: String
  )(implicit ec: ExecutionContext): Future[Either[String, Matched]] = {
    val found  = mutable.ArrayBuffer.empty[ObjectRef]
    val tokens = mutable.Set.empty[String]
    var last   = Option.empty[String]

    def next(token: Option[String], pages: Int): Future[Either[String, Matched]] =
      if (ended()) Future.successful(Left(timeoutMessage))
      else
        session.list(matcher.listPrefix, token).flatMap {
          case Left(failure) => Future.successful(Left(listMessage(failure, listRefused)))
          case Right(page) =>
            val ordered = page.refs.forall { ref =>
              val ascending = last.forall(compareKeys(_, ref.key) < 0)
              last = Some(ref.key)
              ascending
            }
            if (!ordered) Future.successful(Left(MultiObjectMessages.Unordered))
            else {
              found ++= page.refs.iterator
                .filter(ref => !ref.key.endsWith("/") && ref.size > 0 && matcher.matches(ref.key))
                .take(want - found.size)
              page.nextToken match {
                case Some(t) if found.size < want =>
                  if (!tokens.add(t)) Future.successful(Left(MultiObjectMessages.BadListing))
                  else if (pages + 1 >= MultiObjectMessages.MaxListPages) Future.successful(Right(Matched(found.toVector, listBoundHit = true)))
                  else next(Some(t), pages + 1)
                case _ => Future.successful(Right(Matched(found.toVector, listBoundHit = false)))
              }
            }
        }

    next(None, 0)
  }

  private def listMessage(failure: ObjectFailure, listRefused: String): String = failure match {
    case ObjectFailure.Refused        => listRefused
    case ObjectFailure.NotFound       => MultiObjectMessages.BucketNotFound
    case ObjectFailure.Changed        => MultiObjectMessages.Changed
    case ObjectFailure.OverCap        => MultiObjectMessages.BadListing
    case ObjectFailure.BadListing     => MultiObjectMessages.BadListing
    case ObjectFailure.Other(message) => message
  }

  /** The count bound, then the byte bound (whole objects, a prefix of the ordered matches). The first match is always kept, so an oversized one is
   *  refused by name rather than silently left out. */
  private def withinBounds(refs: Vector[ObjectRef]): Vector[ObjectRef] = {
    val counted = refs.take(MultiObjectMessages.MaxObjects)
    var total   = 0L
    counted.zipWithIndex.takeWhile { case (ref, i) =>
      total += math.min(ref.size, MultiObjectMessages.MaxBytes + 1)
      i == 0 || total <= MultiObjectMessages.MaxBytes
    }.map(_._1)
  }

  private def check(
      ref: ObjectRef,
      position: Int,
      explicitFormat: Option[String],
      caps: Caps,
      keyReadable: String => Boolean
  ): Either[String, SelectedObject] =
    ObjectFormat.resolve(explicitFormat, ref.key).left.map(_ => MultiObjectMessages.unknownFormat(position)).flatMap { format =>
      if (ref.size > caps.maxBytes) Left(MultiObjectMessages.at(position, ObjectFormatLimits.message(format, caps)))
      else if (!keyReadable(ref.key)) Left(MultiObjectMessages.unreadableName(position))
      else Right(SelectedObject(position, ref, format))
    }

  private def noMatch(m: Matched): String = if (m.listBoundHit) MultiObjectMessages.NoMatchWithinList else MultiObjectMessages.NoMatch

  /** Every object a read covers, all of them checked. */
  def select(
      session: ObjectBucketSession,
      matcher: ObjectMatcher,
      explicitFormat: Option[String],
      caps: Caps,
      keyReadable: String => Boolean,
      listRefused: String,
      ended: () => Boolean,
      timeoutMessage: String
  )(implicit ec: ExecutionContext): Future[Either[String, Selection]] =
    matching(session, matcher, MultiObjectMessages.MaxObjects + 1, listRefused, ended, timeoutMessage).map(_.flatMap { m =>
      if (m.refs.isEmpty) Left(noMatch(m))
      else {
        val kept = withinBounds(m.refs)
        kept.zipWithIndex
          .foldLeft[Either[String, Vector[SelectedObject]]](Right(Vector.empty)) { case (acc, (ref, i)) =>
            acc.flatMap(done => check(ref, i + 1, explicitFormat, caps, keyReadable).map(done :+ _))
          }
          .map(Selection(_, leftOut = kept.size < m.refs.size || m.listBoundHit))
      }
    })

  /** The connection test's selection: the first matching object only. */
  def first(
      session: ObjectBucketSession,
      matcher: ObjectMatcher,
      explicitFormat: Option[String],
      caps: Caps,
      keyReadable: String => Boolean,
      listRefused: String,
      ended: () => Boolean,
      timeoutMessage: String
  )(implicit ec: ExecutionContext): Future[Either[String, SelectedObject]] =
    matching(session, matcher, 1, listRefused, ended, timeoutMessage).map(_.flatMap { m =>
      m.refs.headOption.toRight(noMatch(m)).flatMap(check(_, 1, explicitFormat, caps, keyReadable))
    })
}
