package com.helio.services.sources

import com.helio.domain.connectors.SchemaUnit
import com.helio.domain.engine.{SchemaField, SchemaReadLimits, SourceReadLimits}
import com.helio.domain.model.{AuthenticatedUser, DataSource, DataSourceId, Page}
import com.helio.infrastructure.persistence.sources.{CountedList, CountedSource, DataSourceRepository, SchemaScope, SourceListRead, SourceListSelect}
import com.helio.services.{ServiceError, SourceReadRefusal}

import scala.concurrent.{ExecutionContext, Future}

/** A source of a list answer and where its column list is: held already, in a later batch of whole lists, or read in segments of its own. */
final case class ListedSource(source: DataSource, columns: SourceColumns)

sealed trait SourceColumns
object SourceColumns {
  final case class Held(fields: Vector[SchemaField])   extends SourceColumns
  /** Read later: `position` in batch `batch`. */
  final case class Packed(batch: Int, position: Int)   extends SourceColumns
  /** A list too long for one batch (in columns or in name characters) of `length` entries at row version `version`, read segment by segment. */
  final case class Ranged(length: Int, version: String) extends SourceColumns
}

/** A sources-list answer. `readBatch(k)` reads the whole lists of batch `k`; `readRange(id, version, length, from)` the next segment of a segmented one. Both
 *  fail when a source changed, grew or was deleted since the answer started, so the response fails rather than mixing versions. */
final case class SourceListing(
    items: Vector[ListedSource],
    total: Int,
    readBatch: Int => Future[Vector[Vector[SchemaField]]],
    readRange: (DataSourceId, String, Int, Int) => Future[Vector[SchemaField]]
)

/** HEL-2239 D5: the column lists of the sources list and of a rename's answer. A page whose lists are together of ordinary size is read at once, with no
 *  claim and a statement count that does not depend on the number of sources. A wider page holds the smallest lists up front and streams the rest: one
 *  claim on the request's unit, for the held lists plus one full batch (a constant), covers it until the response is written. A list wider than the floor is
 *  never scanned before the response starts. */
private[services] final class SourceListReads(dataSourceRepo: DataSourceRepository)(implicit ec: ExecutionContext) {
  import SourceListReads._

  def page(user: AuthenticatedUser, page: Page, tag: Option[String], unit: SchemaUnit): Future[Either[ServiceError, SourceListing]] =
    listing(user, SourceListSelect.Paged(page, tag), unit, claimed = 0L)

  /** One source, as [[page]] would answer it. `claimed` is what [[claimOne]] already charged to `unit`. */
  def one(user: AuthenticatedUser, id: DataSourceId, unit: SchemaUnit, claimed: Long): Future[Either[ServiceError, SourceListing]] =
    listing(user, SourceListSelect.Single(id), unit, claimed).map {
      case Right(found) if found.items.isEmpty => Left(NotFound)
      case other                               => other
    }

  /** Charges `unit` what [[one]] will need for `id`, before anything is written: nothing for a list within the ordinary size (or a badly shaped one, which
   *  is read whole), else one batch. Returns what was charged. */
  def claimOne(user: AuthenticatedUser, id: DataSourceId, unit: SchemaUnit): Future[Either[ServiceError, Long]] =
    counted(user, SourceListSelect.Single(id), _ => Set.empty).flatMap {
      case Left(err) => Future.successful(Left(err))
      case Right(read) =>
        read.sources.headOption match {
          case None                                                                                    => Future.successful(Left(NotFound))
          case Some(c) if !c.shapeOk || SchemaReadLimits.OrdinaryLists.covers(c.columns, c.nameChars) => Future.successful(Right(0L))
          case Some(_)                                                                                 => charge(unit, BatchBytes).map(_.map(_ => BatchBytes))
        }
    }

  private def counted(
      user: AuthenticatedUser,
      select: SourceListSelect,
      held: Vector[CountedSource] => Set[DataSourceId]
  ): Future[Either[ServiceError, SourceListRead]] = {
    def attempt(left: Int): Future[Either[ServiceError, SourceListRead]] =
      dataSourceRepo.readSourceList(user, select, SchemaReadLimits.OrdinaryLists.MaxColumns.toInt, held).flatMap {
        case Some(read)       => Future.successful(Right(read))
        case None if left > 1 => attempt(left - 1)
        case None             => Future.successful(Left(SourceReadRefusal.connectorFailure(SourceReadLimits.SourceRowsBusyMessage)))
      }
    attempt(Attempts)
  }

  private def charge(unit: SchemaUnit, bytes: Long): Future[Either[ServiceError, Unit]] =
    unit.openFor(bytes).map(_.left.map(SourceReadRefusal.connectorFailure))

  private def listing(user: AuthenticatedUser, select: SourceListSelect, unit: SchemaUnit, claimed: Long): Future[Either[ServiceError, SourceListing]] =
    counted(user, select, upFront).flatMap {
      case Left(err)   => Future.successful(Left(err))
      case Right(read) => listed(user, read, unit, claimed)
    }

  private def listed(user: AuthenticatedUser, read: SourceListRead, unit: SchemaUnit, claimed: Long): Future[Either[ServiceError, SourceListing]] = {
    // A list found badly shaped is read whole before the response starts and fails the request as it always did.
    val unmapped = read.sources.filterNot(_.shapeOk).foldLeft(Future.successful(read.lists)) { (accF, source) =>
      accF.flatMap { acc =>
        dataSourceRepo.readStoredSchemaColumn(source.source.id, SchemaScope.Owned(user)).map(columns => columns.fold(acc)(c => acc + (source.source.id -> c)))
      }
    }
    unmapped.flatMap { held =>
      val (items, batches) = place(read.sources, held)
      val listing = SourceListing(items, read.total, k => readBatch(user, batches(k)), (id, version, length, from) => readRange(user, id, version, length, from))
      val streamed = items.exists(item => !item.columns.isInstanceOf[SourceColumns.Held])
      if (!streamed) Future.successful(Right(listing))
      else {
        val heldSizes = read.sources.filter(c => held.contains(c.source.id))
        val bytes     = SchemaReadLimits.heldBytes(heldSizes.map(_.columns).sum, heldSizes.map(_.nameChars).sum) + BatchBytes
        if (bytes <= claimed) Future.successful(Right(listing))
        else charge(unit, bytes - claimed).map(_.map(_ => listing))
      }
    }
  }

  private def readBatch(user: AuthenticatedUser, batch: Vector[CountedList]): Future[Vector[Vector[SchemaField]]] =
    dataSourceRepo.readWholeLists(user, batch).map(unchanged)

  private def readRange(user: AuthenticatedUser, id: DataSourceId, version: String, length: Int, from: Int): Future[Vector[SchemaField]] =
    dataSourceRepo
      .readListRange(user, id, version, from, length, SchemaReadLimits.ListBatchColumns, SchemaReadLimits.ListBatchNameChars)
      .map(unchanged)

  private def unchanged[A](read: Option[A]): A =
    read.getOrElse(throw new IllegalStateException("a source changed (or an entry does not map) while its column list was being sent"))
}

private[services] object SourceListReads {

  private val Attempts = 3

  private val NotFound: ServiceError = ServiceError.NotFound("Data source not found")

  /** The most one batch holds: what every streamed answer is charged, whatever its width. */
  private val BatchBytes: Long = SchemaReadLimits.heldBytes(SchemaReadLimits.ListBatchColumns, SchemaReadLimits.ListBatchNameChars)

  /** The lists held before the response starts: smallest first while they are together of ordinary size. An empty list always is. */
  private def upFront(sources: Vector[CountedSource]): Set[DataSourceId] = {
    val bySize = sources.filter(_.shapeOk).sortBy(c => (c.columns, c.nameChars))
    val sums   = bySize.scanLeft((0L, 0L)) { case ((columns, chars), c) => (columns + c.columns, chars + c.nameChars) }.drop(1)
    bySize.zip(sums).takeWhile { case (_, (columns, chars)) => SchemaReadLimits.OrdinaryLists.covers(columns, chars) }.map(_._1.source.id).toSet
  }

  /** Where each source's list comes from, in page order, and the batches of whole lists: each at most one batch's columns and name characters, and never
   *  spanning a segmented list (which is read on its own). A badly shaped source that vanished before its whole read has no list: it is left out, never answered
   *  with an empty one. */
  private def place(sources: Vector[CountedSource], held: Map[DataSourceId, Vector[SchemaField]]): (Vector[ListedSource], Vector[Vector[CountedList]]) = {
    var batches = Vector.empty[Vector[CountedList]]
    var open    = false
    var columns = 0L
    var chars   = 0L
    val items = sources.flatMap { c =>
      val where: Option[SourceColumns] =
        held.get(c.source.id).map(SourceColumns.Held(_)).orElse {
          if (!c.shapeOk) None
          // A list past either bound of a batch is read in segments: by its columns, or (few columns, long names) by its name characters.
          else if (c.columns > SchemaReadLimits.OrdinaryLists.MaxColumns || c.nameChars > SchemaReadLimits.ListBatchNameChars) {
            open = false
            Some(SourceColumns.Ranged(c.columns, c.version))
          }
          else {
            if (!open || columns + c.columns > SchemaReadLimits.ListBatchColumns || chars + c.nameChars > SchemaReadLimits.ListBatchNameChars) {
              batches :+= Vector.empty; open = true; columns = 0L; chars = 0L
            }
            batches = batches.init :+ (batches.last :+ c.list)
            columns += c.columns
            chars += c.nameChars
            Some(SourceColumns.Packed(batches.size - 1, batches.last.size - 1))
          }
        }
      where.map(ListedSource(c.source, _))
    }
    (items, batches)
  }
}
