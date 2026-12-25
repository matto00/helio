package com.helio.domain.connectors

import com.helio.domain.engine.SourceReadLimits
import com.helio.services.sources.formats.{ObjectFormatLimits, ObjectFormatParser, ParquetChildProcess}
import com.helio.services.sources.formats.ObjectFormatLimits.Caps
import spray.json.JsValue

import scala.concurrent.{ExecutionContext, Future, blocking}
import scala.util.Try

/** What one union read yields: the rows, which of the two cuts happened, how many objects the read covers, and (newest mode) which one. */
final case class UnionRows(rows: Vector[JsValue], rowCapCut: Boolean, leftOut: Boolean, objectsRead: Int, newest: Option[NewestObject] = None)

/** What one union read is bounded by: the format layer's caps, the row cap, the heap the kept rows may take, the shared large-read gate, and the
 *  read's own deadline. */
final case class UnionLimits(
    caps: Caps,
    rowCap: Int,
    budgetBytes: Long,
    gate: LargeReadGate,
    systemDefault: Long,
    ended: () => Boolean,
    timeoutMessage: String,
    parquetChild: ParquetChildProcess.Settings
)

/** HEL-583 D5: reads the selected objects of a prefix or glob source, under ONE large-read permit taken after the listing. A newest-mode read
 *  (HEL-587) is a selection of one, so it is pinned, capped, charged and typed exactly as a union read is.
 *
 *  Consecutive objects form a group while there are at most [[MaxGroup]] and their read bounds sum to no more than a single-object read may hold; a
 *  group is fetched concurrently, then parsed in name order and each object's bytes dropped. The outcome is exactly that of reading the objects one by
 *  one and stopping at the object that brings `rowCap + 1` rows: an object behind the stop may have been requested but is neither parsed nor allowed
 *  to fail the read, and no further group is requested. Before the stop, the first failure in name order fails the read. The permit is released only
 *  after every request of the group in flight has ended. */
object ObjectUnionRead {

  val MaxGroup: Int = 8

  private final case class Progress(
      objects: Vector[ObjectRows],
      kept: Int,
      tally: RestRowEstimate.Tally,
      charged: Long,
      stopped: Boolean
  )

  /** The connection test of a prefix or glob source: list to the first match (or the newest), check its format and size, then read its metadata. */
  def check(
      client: ObjectStoreClient,
      bucket: String,
      matcher: ObjectMatcher,
      mode: ObjectRefreshMode,
      explicitFormat: Option[String],
      keyReadable: String => Boolean,
      listRefused: String,
      limits: UnionLimits
  )(implicit ec: ExecutionContext): Future[Either[String, Unit]] =
    client.openBucket(bucket).flatMap {
      case Left(err) => Future.successful(Left(err))
      case Right(session) =>
        ObjectSelection
          .first(session, matcher, mode, explicitFormat, limits.caps, keyReadable, listRefused, limits.ended, limits.timeoutMessage)
          .flatMap {
            case Left(err)    => Future.successful(Left(err))
            case Right(first) => session.stat(first.ref).map(_.left.map(readMessage(_, first, limits.caps)))
          }
    }

  def read(
      client: ObjectStoreClient,
      bucket: String,
      matcher: ObjectMatcher,
      mode: ObjectRefreshMode,
      explicitFormat: Option[String],
      keyReadable: String => Boolean,
      listRefused: String,
      limits: UnionLimits,
      account: RowsAccount
  )(implicit ec: ExecutionContext): Future[Either[String, UnionRows]] =
    client.openBucket(bucket).flatMap {
      case Left(err) => Future.successful(Left(err))
      case Right(session) =>
        ObjectSelection
          .select(session, matcher, mode, explicitFormat, limits.caps, keyReadable, listRefused, limits.ended, limits.timeoutMessage)
          .flatMap {
            case Left(err) => Future.successful(Left(err))
            case Right(selection) =>
              limits.gate.withPermit(limits.caps.maxBytes, limits.systemDefault) {
                val start = Progress(Vector.empty, 0, RestRowEstimate.Tally(0L, 0L, 0L, 0L), 0L, stopped = false)
                groups(session, selection.objects, start, limits, account).map(_.flatMap { done =>
                  ObjectRowUnion
                    .union(done.objects, limits.caps.maxCells, limits.budgetBytes, done.tally, done.charged, account)
                    .left.map(err => if (selection.newest.isDefined) ofNewest(err, limits) else err)
                    .map(UnionRows(_, done.stopped, selection.leftOut, selection.objects.size, selection.newest))
                })
              }
          }
    }

  /** The union's two size refusals, reworded for a read of one newest object, where there are no objects to match fewer of. */
  private def ofNewest(err: String, limits: UnionLimits): String =
    if (err == MultiObjectMessages.budget(limits.budgetBytes)) MultiObjectMessages.newestBudget(limits.budgetBytes)
    else if (err == MultiObjectMessages.cells(limits.caps.maxCells)) MultiObjectMessages.newestCells(limits.caps.maxCells)
    else err

  private def bound(o: SelectedObject, caps: Caps): Long = math.min(o.ref.readBound, caps.maxBytes)

  /** How many of `rest`'s first objects are fetched together: at least one. */
  private def groupSize(rest: Vector[SelectedObject], caps: Caps): Int = {
    var total = 0L
    math.max(1, rest.take(MaxGroup).takeWhile { o => total += bound(o, caps); total <= caps.maxBytes }.size)
  }

  private def groups(
      session: ObjectBucketSession,
      rest: Vector[SelectedObject],
      progress: Progress,
      limits: UnionLimits,
      account: RowsAccount
  )(implicit ec: ExecutionContext): Future[Either[String, Progress]] =
    if (rest.isEmpty || progress.stopped) Future.successful(Right(progress))
    else if (limits.ended()) Future.successful(Left(limits.timeoutMessage))
    else {
      val (group, after) = rest.splitAt(groupSize(rest, limits.caps))
      // Every request's outcome is kept, success or failure, so the group is over only when ALL of them are.
      val slots = new Array[Try[Either[ObjectFailure, Array[Byte]]]](group.size)
      val requests = group.zipWithIndex.map { case (o, i) =>
        Future.unit.flatMap(_ => session.read(o.ref, bound(o, limits.caps))).transform(outcome => Try { slots(i) = outcome })
      }
      Future.sequence(requests).flatMap(_ => parse(group, slots, 0, progress, limits, account)).flatMap {
        case Left(err)   => Future.successful(Left(err))
        case Right(next) => groups(session, after, next, limits, account)
      }
    }

  private def parse(
      group: Vector[SelectedObject],
      slots: Array[Try[Either[ObjectFailure, Array[Byte]]]],
      i: Int,
      progress: Progress,
      limits: UnionLimits,
      account: RowsAccount
  )(implicit ec: ExecutionContext): Future[Either[String, Progress]] =
    if (i == group.size || progress.stopped) Future.successful(Right(progress))
    else {
      val o       = group(i)
      val outcome = slots(i)
      slots(i) = null // the bytes are dropped once parsed
      outcome.get match {
        case Left(failure)                  => Future.successful(Left(readMessage(failure, o, limits.caps)))
        case Right(_) if limits.ended()     => Future.successful(Left(limits.timeoutMessage))
        case Right(bytes) =>
          Future(blocking(ObjectFormatParser.parse(bytes, o.format, limits.caps, limits.parquetChild))).flatMap {
            case Left(err)   => Future.successful(Left(o.labelled(err)))
            case Right(rows) =>
              keep(o, rows, progress, limits, account) match {
                case Left(err)   => Future.successful(Left(err))
                case Right(next) => parse(group, slots, i + 1, next, limits, account)
              }
          }
      }
    }

  /** Adds one object's rows, cut to the row cap, and charges them to the rows pool. */
  private def keep(o: SelectedObject, rows: Vector[JsValue], progress: Progress, limits: UnionLimits, account: RowsAccount): Either[String, Progress] = {
    val room  = limits.rowCap - progress.kept
    val kept  = rows.take(room)
    val tally = RestRowEstimate.tally(kept)
    val bytes = SourceReadLimits.restRowBytes(tally.rows, tally.values, tally.keys, tally.chars)
    if (progress.charged + bytes > limits.budgetBytes)
      Left(if (o.newest) MultiObjectMessages.newestBudget(limits.budgetBytes) else MultiObjectMessages.budget(limits.budgetBytes))
    else if (account != null && !account.charge(bytes)) Left(SourceReadLimits.SourceRowsBusyMessage)
    else
      Right(Progress(progress.objects :+ ObjectRows(o.position, kept), progress.kept + kept.size, progress.tally + tally, progress.charged + bytes,
        stopped = rows.size > room))
  }

  private def readMessage(failure: ObjectFailure, o: SelectedObject, caps: Caps): String = failure match {
    case ObjectFailure.Refused                        => MultiObjectMessages.ReadRefused
    case ObjectFailure.NotFound | ObjectFailure.Changed => MultiObjectMessages.Changed
    case ObjectFailure.OverCap                        => o.labelled(ObjectFormatLimits.message(o.format, caps))
    case ObjectFailure.BadListing                     => MultiObjectMessages.BadListing
    case ObjectFailure.Other(message)                 => message
  }
}
