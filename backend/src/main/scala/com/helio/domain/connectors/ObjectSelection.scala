package com.helio.domain.connectors

import com.helio.services.sources.formats.{ObjectFormat, ObjectFormatLimits}
import com.helio.services.sources.formats.ObjectFormatLimits.Caps

import java.nio.charset.StandardCharsets
import java.time.Instant
import java.util.Arrays
import scala.collection.mutable
import scala.concurrent.{ExecutionContext, Future}

/** One object to read: its place among the selected objects (1-based, name order) and its format. `newest` = it is the newest-mode pick, so its own
 *  errors say that instead of a position. */
final case class SelectedObject(position: Int, ref: ObjectRef, format: ObjectFormat, newest: Boolean = false) {

  /** `message` about this object, saying which object it is. */
  def labelled(message: String): String =
    if (newest) MultiObjectMessages.newestObject(message) else MultiObjectMessages.at(position, message)
}

/** The objects one read covers, in name order; `leftOut` = a bound (count, bytes or listing) may have left matching objects out. `newest` is the
 *  object a newest-mode read picked. */
final case class Selection(objects: Vector[SelectedObject], leftOut: Boolean, newest: Option[NewestObject] = None)

/** HEL-583 D4, HEL-587 D4: from a bucket listing to the objects a read covers. Provider-neutral, and the one place the two modes differ.
 *
 *  Keys ending in `/` and zero-byte objects are skipped. The listed keys must be strictly ascending in UTF-8 byte order, across pages too: that is
 *  what makes "the first N by name" true without holding every name, lets a union's listing stop early, and lets a newest read break a tie by taking
 *  the later entry. A newest read examines every listed name and never stops early. Every selected object is checked (format, size, name) before any
 *  content is read. */
object ObjectSelection {

  private final case class Matched(refs: Vector[ObjectRef], listBoundHit: Boolean)

  private def compareKeys(a: String, b: String): Int =
    Arrays.compareUnsigned(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8))

  /** The page walk both modes share: at most [[MultiObjectMessages.MaxListPages]] pages, the key order checked, the deadline honoured. `onPage` gets
   *  each page's matching objects in name order; `enough` ends the walk early. `Right(true)` = the last allowed page still named another. */
  private def walk(
      session: ObjectBucketSession,
      matcher: ObjectMatcher,
      listRefused: String,
      ended: () => Boolean,
      timeoutMessage: String,
      enough: () => Boolean
  )(onPage: Iterator[ObjectRef] => Unit)(implicit ec: ExecutionContext): Future[Either[String, Boolean]] = {
    val tokens = mutable.Set.empty[String]
    var last   = Option.empty[String]

    def next(token: Option[String], pages: Int): Future[Either[String, Boolean]] =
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
              onPage(page.refs.iterator.filter(ref => !ref.key.endsWith("/") && ref.size > 0 && matcher.matches(ref.key)))
              page.nextToken match {
                case Some(t) if !enough() =>
                  if (!tokens.add(t)) Future.successful(Left(MultiObjectMessages.BadListing))
                  else if (pages + 1 >= MultiObjectMessages.MaxListPages) Future.successful(Right(true))
                  else next(Some(t), pages + 1)
                case _ => Future.successful(Right(false))
              }
            }
        }

    next(None, 0)
  }

  /** The first `want` matching objects in name order. */
  private def matching(
      session: ObjectBucketSession,
      matcher: ObjectMatcher,
      want: Int,
      listRefused: String,
      ended: () => Boolean,
      timeoutMessage: String
  )(implicit ec: ExecutionContext): Future[Either[String, Matched]] = {
    val found = mutable.ArrayBuffer.empty[ObjectRef]
    walk(session, matcher, listRefused, ended, timeoutMessage, () => found.size >= want)(page => found ++= page.take(want - found.size))
      .map(_.map(boundHit => Matched(found.toVector, boundHit)))
  }

  /** HEL-587 D2: the matching object written last, of equal times the last key. It needs the whole listing: a listing cut at its bound, or a matching
   *  object with no valid write time, might hide a newer one, so both fail the read. */
  private def latest(
      session: ObjectBucketSession,
      matcher: ObjectMatcher,
      listRefused: String,
      ended: () => Boolean,
      timeoutMessage: String
  )(implicit ec: ExecutionContext): Future[Either[String, (ObjectRef, Instant)]] = {
    var best    = Option.empty[(ObjectRef, Instant)]
    var timeless = false
    walk(session, matcher, listRefused, ended, timeoutMessage, () => false) { page =>
      page.foreach { ref =>
        ref.written match {
          case None => timeless = true
          // Keys arrive ascending, so "not earlier" takes the later name of two equal times.
          case Some(time) => if (best.forall { case (_, newest) => !time.isBefore(newest) }) best = Some(ref -> time)
        }
      }
    }.map(_.flatMap { boundHit =>
      if (boundHit) Left(MultiObjectMessages.NewestNotCertain)
      else if (timeless) Left(MultiObjectMessages.NoWriteTime)
      else best.toRight(MultiObjectMessages.NoMatch)
    })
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
      keyReadable: String => Boolean,
      newest: Boolean
  ): Either[String, SelectedObject] = {
    def label(message: String): String =
      if (newest) MultiObjectMessages.newestObject(message) else MultiObjectMessages.at(position, message)
    ObjectFormat.resolve(explicitFormat, ref.key).left.map(_ => label(MultiObjectMessages.UnknownFormat)).flatMap { format =>
      if (ref.size > caps.maxBytes) Left(label(ObjectFormatLimits.message(format, caps)))
      else if (!keyReadable(ref.key)) Left(label(MultiObjectMessages.UnreadableName))
      else Right(SelectedObject(position, ref, format, newest))
    }
  }

  private def noMatch(m: Matched): String = if (m.listBoundHit) MultiObjectMessages.NoMatchWithinList else MultiObjectMessages.NoMatch

  /** Every object a read covers, all of them checked. A newest read covers exactly one, and the union's count and byte bounds do not apply to it. */
  def select(
      session: ObjectBucketSession,
      matcher: ObjectMatcher,
      mode: ObjectRefreshMode,
      explicitFormat: Option[String],
      caps: Caps,
      keyReadable: String => Boolean,
      listRefused: String,
      ended: () => Boolean,
      timeoutMessage: String
  )(implicit ec: ExecutionContext): Future[Either[String, Selection]] =
    mode match {
      case ObjectRefreshMode.Newest =>
        latest(session, matcher, listRefused, ended, timeoutMessage).map(_.flatMap { case (ref, written) =>
          check(ref, 1, explicitFormat, caps, keyReadable, newest = true)
            .map(o => Selection(Vector(o), leftOut = false, newest = Some(NewestObject(ref.key, written))))
        })
      case ObjectRefreshMode.Same =>
        matching(session, matcher, MultiObjectMessages.MaxObjects + 1, listRefused, ended, timeoutMessage).map(_.flatMap { m =>
          if (m.refs.isEmpty) Left(noMatch(m))
          else {
            val kept = withinBounds(m.refs)
            kept.zipWithIndex
              .foldLeft[Either[String, Vector[SelectedObject]]](Right(Vector.empty)) { case (acc, (ref, i)) =>
                acc.flatMap(done => check(ref, i + 1, explicitFormat, caps, keyReadable, newest = false).map(done :+ _))
              }
              .map(Selection(_, leftOut = kept.size < m.refs.size || m.listBoundHit))
          }
        })
    }

  /** The connection test's selection: the first matching object, or the newest one. */
  def first(
      session: ObjectBucketSession,
      matcher: ObjectMatcher,
      mode: ObjectRefreshMode,
      explicitFormat: Option[String],
      caps: Caps,
      keyReadable: String => Boolean,
      listRefused: String,
      ended: () => Boolean,
      timeoutMessage: String
  )(implicit ec: ExecutionContext): Future[Either[String, SelectedObject]] =
    mode match {
      case ObjectRefreshMode.Newest =>
        latest(session, matcher, listRefused, ended, timeoutMessage).map(_.flatMap { case (ref, _) =>
          check(ref, 1, explicitFormat, caps, keyReadable, newest = true)
        })
      case ObjectRefreshMode.Same =>
        matching(session, matcher, 1, listRefused, ended, timeoutMessage).map(_.flatMap { m =>
          m.refs.headOption.toRight(noMatch(m)).flatMap(check(_, 1, explicitFormat, caps, keyReadable, newest = false))
        })
    }
}
