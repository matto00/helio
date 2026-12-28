package com.helio.services.patchsets

import com.helio.api.protocols.sources.DataSourceResponse
import com.helio.domain.connectors.SchemaUnit
import com.helio.domain.engine.{FileSourceMessages, SchemaReadLimits}
import com.helio.domain.model.{AuthenticatedUser, DataSource, DataSourceColumns, DataSourceId, GcsSource, S3Source}
import com.helio.infrastructure.persistence.sources.{DataSourceRepository, SchemaScope}
import com.helio.services.{ServiceError, SourceReadRefusal}
import com.helio.services.sources.{HeldColumns, StoredSchemaLists, StoredSchemaRef, StoredSchemaStep}
import PatchSetApplyServiceJson._
import spray.json._

import scala.concurrent.{ExecutionContext, Future}

/** HEL-2239 D7: the column lists of a patch set's data-source edits. A list is read once per request. Every state of that source (prior, after, resulting)
 *  is the response without a list, plus one JSON list element. The parsed list is kept only for a source another edit of the set reads
 *  ([[PatchSetListReaders]]); otherwise it is dropped, and its share of the pool given back, once that element exists. */
private[patchsets] object PatchSetSourceStates {

  private val Field = "inferredSchema"

  /** The parsed lists the already resolved edits of this set kept. */
  def held(resolved: Vector[ResolvedEdit]): HeldColumns =
    HeldColumns(resolved.flatMap(priorOf).collect { case (source, _) if source.inferredSchema.nonEmpty => source.id -> (source.ownerId -> source.inferredSchema) }.toMap)

  private def priorOf(edit: ResolvedEdit): Option[(DataSource, Option[JsValue])] = edit.action match {
    case ResolvedAction.DataSourceUpdate(_, _, prior) => Some(prior -> edit.priorStateJson)
    case ResolvedAction.DataSourceDelete(_, prior)    => Some(prior -> edit.priorStateJson)
    case _                                            => None
  }

  /** `source` (just read, with no list), with its list attached if `readers` names it, and its state as JSON. An earlier edit of the same source answers
   *  both. */
  def prior(
      source: DataSource,
      user: AuthenticatedUser,
      dataSourceRepo: DataSourceRepository,
      unit: SchemaUnit,
      earlier: Vector[ResolvedEdit],
      readers: Set[DataSourceId]
  )(implicit ec: ExecutionContext): Future[Either[ServiceError, (DataSource, JsValue)]] = {
    val seen = earlier.flatMap(priorOf).collect { case (s, Some(json)) => s.id -> (s -> json) }.toMap
    seen.get(source.id) match {
      case Some(known) => Future.successful(Right(known))
      case None        => read(source, user, dataSourceRepo, unit, seen.values.map(_._2), keep = readers.contains(source.id))
    }
  }

  /** [[prior]]'s state for undo, which has no resolved edits and reads no list again: `already` are the states it has built for the set so far, none of
   *  them `source`'s. */
  def priorBeside(
      source: DataSource,
      user: AuthenticatedUser,
      dataSourceRepo: DataSourceRepository,
      unit: SchemaUnit,
      already: Iterable[JsValue]
  )(implicit ec: ExecutionContext): Future[Either[ServiceError, JsValue]] =
    read(source, user, dataSourceRepo, unit, already, keep = false).map(_.map(_._2))

  private def read(
      source: DataSource,
      user: AuthenticatedUser,
      dataSourceRepo: DataSourceRepository,
      unit: SchemaUnit,
      already: Iterable[JsValue],
      keep: Boolean
  )(implicit ec: ExecutionContext): Future[Either[ServiceError, (DataSource, JsValue)]] = {
    val lists = new StoredSchemaLists(dataSourceRepo)
    val scope = SchemaScope.Owned(user)
    val gone  = ServiceError.NotFound("Data source not found")
    lists.plan(Vector(StoredSchemaRef(source.id, scope, Some(gone)))).flatMap {
      case Left(err) => Future.successful(Left(err))
      case Right(step) =>
        charge(step, already, unit).flatMap {
          case Left(message) => Future.successful(Left(SourceReadRefusal.connectorFailure(wordingFor(source, message))))
          case Right(parsed) =>
            lists.readCharged(step).map { result =>
              val built = result.flatMap(_.get(source.id, scope).toRight(gone)).map { columns =>
                val state: JsValue = dataSourceResponseFormat.write(DataSourceResponse.fromDomain(source, columns))
                (if (keep) DataSourceColumns.attach(source, columns) else source) -> state
              }
              if (!keep) parsed.foreach(_.release()) // nothing references the parsed list past this point
              built
            }
        }
    }
  }

  /** A `gcs` or `s3` source has no root selector, so its too-wide refusal says what its owner can do (HEL-2284). */
  private def wordingFor(source: DataSource, message: String): String = source match {
    case _: GcsSource | _: S3Source => FileSourceMessages.of(message)
    case _                          => message
  }

  /** Nothing while the set's lists are together of ordinary size. Past that, the list and its JSON copy while both live. What is returned, to release once
   *  the list is dropped, is that less the copy's own ([[SchemaReadLimits.stateCopyBytes]]). */
  private def charge(step: StoredSchemaStep, already: Iterable[JsValue], unit: SchemaUnit)(implicit ec: ExecutionContext) = {
    val names = already.toVector.flatMap(_.asJsObject.fields.get(Field)).collect { case JsArray(columns) => columns }.flatten
      .flatMap(_.asJsObject.fields.get("name")).collect { case JsString(name) => name }
    if (SchemaReadLimits.OrdinaryLists.covers(names.size + step.columns, names.iterator.map(_.length.toLong).sum + step.nameChars))
      Future.successful(Right(None))
    else if (step.columns > Int.MaxValue) Future.successful(Left(SchemaReadLimits.TooWideMessage))
    else {
      val columns = step.columns.toInt
      val copy    = SchemaReadLimits.stateCopyBytes(columns, step.nameChars)
      unit.openForState(kept = copy, parsed = SchemaReadLimits.stateBothBytes(columns, step.nameChars) - copy).map(_.map(Some(_)))
    }
  }

  /** `source`'s state carrying the list `prior` carries. */
  def state(source: DataSource, prior: Option[JsValue]): JsValue = {
    val base = dataSourceResponseFormat.write(DataSourceResponse.fromDomain(source, Vector.empty)).asJsObject
    prior.flatMap(_.asJsObject.fields.get(Field)).fold(base)(list => JsObject(base.fields.updated(Field, list)))
  }
}
