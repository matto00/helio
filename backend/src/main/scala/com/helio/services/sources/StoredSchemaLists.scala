package com.helio.services.sources

import com.helio.domain.connectors.{RowsHold, SchemaUnit, SqlRowsClaim}
import com.helio.domain.engine.{SchemaField, SchemaReadLimits, SourceReadLimits}
import com.helio.domain.model.{DataSource, DataSourceColumns, DataSourceId, UserId}
import com.helio.infrastructure.persistence.sources.{DataSourceRepository, SchemaScope, StoredSchemaRead, StoredSchemaSize}
import com.helio.services.{ServiceError, SourceReadRefusal}

import scala.concurrent.{ExecutionContext, Future}

/** One stored column list a step needs: the source, whose view it is read in, and what a source that is not there means (`Some`: the step's error;
 *  `None`: absent, as analyze treats a secondary it cannot see). */
private[services] final case class StoredSchemaRef(id: DataSourceId, scope: SchemaScope, missing: Option[ServiceError] = None)

/** The lists a step read: `get` answers only for a source that is visible in the scope asked for. */
private[services] final class StoredSchemaLookup(
    visible: Set[(DataSourceId, SchemaScope)],
    lists: Map[DataSourceId, Vector[SchemaField]],
    versions: Map[DataSourceId, String] = Map.empty
) {
  def get(id: DataSourceId, scope: SchemaScope): Option[Vector[SchemaField]] = if (visible((id, scope))) lists.get(id) else None

  /** The row version the list of `id` was counted at. */
  def version(id: DataSourceId): Option[String] = versions.get(id)

  /** Every list read, each source once. */
  def all: Iterable[Vector[SchemaField]] = lists.values

  /** This lookup with lists the caller already holds. */
  def including(more: Set[(DataSourceId, SchemaScope)], held: Map[DataSourceId, Vector[SchemaField]]): StoredSchemaLookup =
    if (more.isEmpty) this else new StoredSchemaLookup(visible ++ more, lists ++ held, versions)
}

/** HEL-2239 D7: lists the request already holds, each with its source's owner. A later read of the same request uses them as they are, neither read nor
 *  charged again, in any view that owner is visible in: their own, the owner's, or the internal one. */
private[services] final case class HeldColumns(lists: Map[DataSourceId, (UserId, Vector[SchemaField])]) {
  def covers(ref: StoredSchemaRef): Boolean = lists.get(ref.id).exists { case (owner, _) =>
    ref.scope match {
      case SchemaScope.Owned(user)    => user.id == owner
      case SchemaScope.OwnedBy(other) => other == owner
      case SchemaScope.Internal       => true
    }
  }

  def columns: Long   = lists.valuesIterator.map(_._2.size.toLong).sum
  def nameChars: Long = lists.valuesIterator.flatMap(_._2.iterator.map(_.name.length.toLong)).sum
}

private[services] object HeldColumns {
  val Empty: HeldColumns = HeldColumns(Map.empty)
}

/** HEL-2238 D2, HEL-2239 D3/D4: the one place a step reads stored column lists. A Sleeper-sized list parses to ~390 MiB, above the whole 352 MiB rows
 *  pool, so a list is a streamed projection (`DataSourceRepository.readStoredSchemas`), and one step is:
 *  1. one precount per scope; a source seen through two scopes is counted and read once;
 *  2. lists that are together of ordinary size ([[SchemaReadLimits.OrdinaryLists]]) are read at once: no claim, no unit, no per-user slot;
 *  3. otherwise the estimate of the whole step ([[SchemaReadLimits.heldBytes]] of the summed counts) is too wide (422) if it cannot fit even if the request
 *     were alone, because of the pool's size or of what the request's open unit already holds;
 *  4. else one claim makes the step's only waiting acquisition, LAST (after every other wait of the step), so the request never holds this claim while
 *     waiting for another;
 *  5. each list is read once, and the claim is released exactly once.
 *
 *  How long the claim is held is the caller's choice: [[withLists]] takes a `RowsHold` of its own and closes it when the step's work ends (a list that
 *  is only looked at); [[heldBy]] charges the request's [[SchemaUnit]], which keeps it until the response that carries the lists is written.
 *  A refusal is the one the route already gives a read limit ([[SourceReadRefusal]]: busy 503, too wide 422). A stored list whose shape the projection cannot
 *  map is read whole, explicitly, and uncharged (it fails as it did before); it adds nothing to the estimate. */
private[services] final class StoredSchemaLists(dataSourceRepo: DataSourceRepository)(implicit ec: ExecutionContext) {
  import StoredSchemaLists._

  /** Runs `f` with the lists of `refs`, inside a request with a unit of its own. With no ref, `f` runs at once. The claim, if one was needed, is released
   *  when `f`'s future completes. A ref `held` covers is answered from it. */
  def withLists[A](refs: Vector[StoredSchemaRef], unit: SchemaUnit, held: HeldColumns = HeldColumns.Empty)(
      f: StoredSchemaLookup => Future[Either[ServiceError, A]]
  ): Future[Either[ServiceError, A]] = {
    val (covered, rest) = refs.partition(held.covers)
    within(rest, () => (unit.sqlRowsClaim, unit.heldBytes)) { lookup =>
      f(lookup.including(covered.map(r => (r.id, r.scope)).toSet, covered.map(r => r.id -> held.lists(r.id)._2).toMap))
    }
  }

  /** [[withLists]] for a request that holds no unit. */
  def withLists[A](refs: Vector[StoredSchemaRef])(f: StoredSchemaLookup => Future[Either[ServiceError, A]]): Future[Either[ServiceError, A]] =
    within(refs, () => (SqlRowsClaim.default, 0L))(f)

  /** The lists of `refs`, charged to `unit` (opened by this call when the lists are above the floor) and held by it. */
  def heldBy(refs: Vector[StoredSchemaRef], unit: SchemaUnit): Future[Either[ServiceError, StoredSchemaLookup]] =
    if (refs.isEmpty) Future.successful(Right(Empty))
    else
      plan(refs).flatMap {
        case Left(err)   => Future.successful(Left(err))
        case Right(step) => readHeld(step, unit)
      }

  /** The precount of `refs`, for a caller that decides what to read from the sizes. A ref with a `missing` error that is not visible is that error. */
  def plan(refs: Vector[StoredSchemaRef]): Future[Either[ServiceError, StoredSchemaStep]] = {
    val scopes = refs.map(_.scope).distinct
    scopes.foldLeft(Future.successful(Map.empty[(DataSourceId, SchemaScope), StoredSchemaSize])) { (accF, scope) =>
      accF.flatMap { acc =>
        dataSourceRepo.storedSchemaSizes(refs.filter(_.scope == scope).map(_.id).toSet, scope)
          .map(sizes => acc ++ sizes.map { case (id, size) => (id, scope) -> size })
      }
    }.map { seen =>
      refs.find(r => r.missing.isDefined && !seen.contains((r.id, r.scope))).flatMap(_.missing).toLeft(StoredSchemaStep(refs, seen))
    }
  }

  /** [[heldBy]] from a plan already made. */
  def readHeld(step: StoredSchemaStep, unit: SchemaUnit): Future[Either[ServiceError, StoredSchemaLookup]] =
    if (step.ordinary) read(step, step.sizes)
    else
      unit.openFor(step.estimate).flatMap {
        case Left(message) => Future.successful(Left(SourceReadRefusal.connectorFailure(message)))
        case Right(())     => read(step, step.sizes)
      }

  /** A plan of ordinary size, read with no claim. */
  def readOrdinary(step: StoredSchemaStep): Future[Either[ServiceError, StoredSchemaLookup]] = {
    require(step.ordinary, "only lists of ordinary size are read without a claim")
    read(step, step.sizes)
  }

  /** `source` with its stored list attached and charged to `unit` ([[heldBy]]), for an answer that carries the list. A source that is no longer there when
   *  its list is read is not found: it is never answered with an empty list. */
  def held(source: DataSource, scope: SchemaScope, unit: SchemaUnit): Future[Either[ServiceError, DataSource]] = {
    val gone = ServiceError.NotFound("Data source not found")
    heldBy(Vector(StoredSchemaRef(source.id, scope, Some(gone))), unit).map {
      _.flatMap(lookup => lookup.get(source.id, scope).map(DataSourceColumns.attach(source, _)).toRight(gone))
    }
  }

  /** The lists of a plan the caller has already charged for (a patch-set edit, which charges its JSON copy with the list). */
  def readCharged(step: StoredSchemaStep): Future[Either[ServiceError, StoredSchemaLookup]] = read(step, step.sizes)

  private def within[A](refs: Vector[StoredSchemaRef], claim: () => (SqlRowsClaim, Long))(
      f: StoredSchemaLookup => Future[Either[ServiceError, A]]
  ): Future[Either[ServiceError, A]] =
    if (refs.isEmpty) f(Empty)
    else
      plan(refs).flatMap {
        case Left(err) => Future.successful(Left(err))
        case Right(step) =>
          if (step.ordinary) read(step, step.sizes).flatMap(andThen(f))
          else {
            val (rows, unitHeld) = claim()
            claimed(step, rows, unitHeld)(f)
          }
      }

  private def claimed[A](step: StoredSchemaStep, rows: SqlRowsClaim, unitHeld: Long)(
      f: StoredSchemaLookup => Future[Either[ServiceError, A]]
  ): Future[Either[ServiceError, A]] = {
    val estimate = step.estimate
    // Own charges: a claim beside an open unit that could not fit beside what the unit holds is too wide, not busy: a retry could not help.
    if (estimate > rows.pool.capacity - unitHeld) Future.successful(Left(SourceReadRefusal.connectorFailure(SchemaReadLimits.TooWideMessage)))
    else {
      val hold = new RowsHold(rows.pool, rows.budget())
      val work: Future[Either[ServiceError, A]] = hold.claim(estimate).flatMap {
        case false => Future.successful(Left(SourceReadRefusal.connectorFailure(SourceReadLimits.SourceRowsBusyMessage)))
        case true  => read(step, step.sizes).flatMap(andThen(f))
      }
      // Closed exactly once, whichever way the step ends (a thrown failure too); `close` is idempotent.
      work.transform { r => hold.close(); r }
    }
  }

  private def andThen[A](f: StoredSchemaLookup => Future[Either[ServiceError, A]])(read: Either[ServiceError, StoredSchemaLookup]): Future[Either[ServiceError, A]] =
    read match {
      case Left(err)     => Future.successful(Left(err))
      case Right(lookup) => f(lookup)
    }

  /** Each list of `step` once: a mapped one by the projected read of its scope, stopping past `limits`; a badly shaped one whole, as before. */
  private def read(step: StoredSchemaStep, limits: Map[(DataSourceId, SchemaScope), StoredSchemaSize]): Future[Either[ServiceError, StoredSchemaLookup]] = {
    val (mapped, unmapped) = limits.toVector.partition(_._2.shapeOk)
    val projected = mapped.groupBy(_._1._2).foldLeft(Future.successful[Either[ServiceError, Map[DataSourceId, Vector[SchemaField]]]](Right(Map.empty))) {
      case (accF, (scope, entries)) =>
        accF.flatMap {
          case Left(err) => Future.successful(Left(err))
          case Right(acc) =>
            dataSourceRepo.readStoredSchemas(scope, entries.map { case ((id, _), size) => id -> size }.toMap).map {
              case StoredSchemaRead.Lists(lists) => Right(acc ++ lists)
              case StoredSchemaRead.Grew         => Left(SourceReadRefusal.connectorFailure(SourceReadLimits.SourceRowsBusyMessage))
            }
        }
    }
    unmapped.foldLeft(projected) { case (accF, ((id, scope), _)) =>
      accF.flatMap {
        case Left(err)  => Future.successful(Left(err))
        case Right(acc) => dataSourceRepo.readStoredSchemaColumn(id, scope).map(columns => Right(columns.fold(acc)(c => acc + (id -> c))))
      }
    }.map(_.flatMap { lists =>
      // A source deleted between the two reads is as absent as one that was never there.
      step.refs.find(r => r.missing.isDefined && !lists.contains(r.id)).flatMap(_.missing)
        .toLeft(new StoredSchemaLookup(step.visible, lists, limits.map { case ((id, _), size) => id -> size.version }))
    })
  }
}

private[services] object StoredSchemaLists {
  private val Empty = new StoredSchemaLookup(Set.empty, Map.empty)
}

/** One step's reads: what was asked, and what each (source, scope) pair that exists holds. */
private[services] final case class StoredSchemaStep(refs: Vector[StoredSchemaRef], seen: Map[(DataSourceId, SchemaScope), StoredSchemaSize]) {

  val visible: Set[(DataSourceId, SchemaScope)] = seen.keySet

  /** Each source once, through the first ref that saw it. */
  val sizes: Map[(DataSourceId, SchemaScope), StoredSchemaSize] =
    refs.map(r => (r.id, r.scope)).filter(seen.contains).distinctBy(_._1).map(key => key -> seen(key)).toMap

  val columns: Long   = sizes.values.filter(_.shapeOk).map(_.columns.toLong).sum
  val nameChars: Long = sizes.values.filter(_.shapeOk).map(_.nameChars).sum

  def ordinary: Boolean = SchemaReadLimits.OrdinaryLists.covers(columns, nameChars)

  /** What holding every list of the step costs. */
  def estimate: Long = if (columns > Int.MaxValue) Long.MaxValue else SchemaReadLimits.heldBytes(columns.toInt, nameChars)

  /** The same step for only the refs of `keep`. */
  def only(keep: Vector[StoredSchemaRef]): StoredSchemaStep = StoredSchemaStep(keep, seen)
}
