package com.helio.services.pipelines

import com.helio.domain.connectors.SchemaUnit
import com.helio.domain.engine.SchemaField
import com.helio.domain.model.{DataSourceId, PipelineId, SchemaDrift, TypeChangedColumn, UserId}
import com.helio.infrastructure.persistence.pipelines.{BaselineSize, DriftEntry, DriftRead, PipelineRepository}
import com.helio.services.{ServiceError, SourceReadRefusal}
import org.slf4j.LoggerFactory

import scala.concurrent.{ExecutionContext, Future}

/** HEL-2239 D4: the drift of a pipeline's primary source against its stored baseline, from the database's comparison. Equal to
 *  `PipelineSchemaDrift.diff(baseline, current)` as the response shows it (names and types; the diff's three lists sorted by name). */
private[pipelines] final class PipelineDriftRead(pipelineRepo: PipelineRepository)(implicit ec: ExecutionContext) {

  private val log = LoggerFactory.getLogger(classOf[PipelineService])

  /** The baseline's size, `None` when there is nothing to compare: no baseline, or one of a shape that does not map (a warning, never a failure). */
  def baselineSize(pipelineId: PipelineId): Future[Option[BaselineSize]] =
    pipelineRepo.lastSourceSchemaSizeInternal(pipelineId).map {
      case Some(size) if !size.shapeOk =>
        log.warn(s"HEL-462: failed to parse last_source_schema baseline for pipeline ${pipelineId.value}")
        None
      case other => other
    }

  /** `current` is the owner's view of the primary source as this request read it, at `listVersion`. With an open `unit` the differences are charged to it
   *  as they arrive, and an added or retyped column is the entry `current` already holds; a request of ordinary size charges nothing. */
  def drift(
      pipelineId: PipelineId,
      sourceId: Option[DataSourceId],
      ownerId: UserId,
      current: Vector[SchemaField],
      listVersion: Option[String],
      unit: SchemaUnit
  ): Future[Either[ServiceError, Option[SchemaDrift]]] = {
    var refusal: Option[String] = None
    val charge: Long => Boolean = bytes =>
      !unit.isOpen || (unit.charge(bytes) match {
        case Left(message) => refusal = Some(message); false
        case Right(())     => true
      })
    // A pipeline without a root compares against an empty list: no source has the empty id.
    val source = sourceId.getOrElse(DataSourceId(""))
    def read(version: Option[String]): Future[DriftRead] = pipelineRepo.diffLastSourceSchemaInternal(pipelineId, source, ownerId, version, charge)

    read(if (unit.isOpen) listVersion else None)
      .flatMap {
        // The source was written since the list was read: compare again, every entry carrying its own name (the later version, as two reads may see).
        case DriftRead.VersionChanged => read(None)
        case other                    => Future.successful(other)
      }
      .map {
        case DriftRead.Entries(entries) => Right(toDrift(entries, current))
        case DriftRead.Refused          => Left(SourceReadRefusal.connectorFailure(refusal.getOrElse("")))
        case DriftRead.VersionChanged   => throw new IllegalStateException("a comparison by name has no version to change")
      }
  }

  private def toDrift(entries: Vector[DriftEntry], current: Vector[SchemaField]): Option[SchemaDrift] =
    if (entries.isEmpty) None
    else {
      def held(e: DriftEntry): SchemaField =
        if (e.name.isEmpty) current(e.position - 1) else SchemaField(e.name.get, e.current.get)
      val (removed, present) = entries.partition(_.current.isEmpty)
      val (added, retyped)   = present.partition(_.previous.isEmpty)
      Some(SchemaDrift(
        addedColumns       = added.map(held).sortBy(_.name),
        removedColumns     = removed.map(e => SchemaField(e.name.get, e.previous.get)).sortBy(_.name),
        typeChangedColumns = retyped.map { e =>
          val now = held(e)
          TypeChangedColumn(now.name, previousType = e.previous.get, currentType = now.`type`)
        }.sortBy(_.name)
      ))
    }
}
