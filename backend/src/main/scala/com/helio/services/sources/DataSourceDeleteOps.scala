package com.helio.services.sources

import com.helio.services.ServiceError
import com.helio.domain.connectors.SqlPoolRegistry
import com.helio.domain.model._
import com.helio.infrastructure.persistence.sources.ConnectorRepository
import com.helio.infrastructure.persistence.sources.DataSourceReferenceRepository.SourceReferences
import SourceConfigParsing._
import spray.json._

import org.postgresql.util.PSQLException

import java.util.UUID
import scala.concurrent.Future
import scala.util.Try

private[sources] trait DataSourceDeleteOps { self: DataSourceService =>

  /** HEL-989 (owner ruling `any-reference`) widened by HEL-1252: 409s whenever ANY persisted config
   *  references `sourceId` -- a pipeline root, a join/lookup/union secondary input, an upsert target, or a
   *  form-panel binding (`DataSourceReferenceRepository`, design.md D1). Visible referencing resources are
   *  named; ones the caller cannot see are counted, never named.
   *
   *  Deleting a multi-root source used to succeed and silently cascade `pipeline_roots -> outputs -> panels`;
   *  a sole root made V99's `hel913_prevent_zero_root_pipelines` trigger raise (P0001); the config references
   *  have no FK and would dangle until run/analyze/submit time. The user removes the reference first.
   *
   *  The check runs BEFORE `deleteFileF` so a refused delete never destroys the backing file. The P0001
   *  recover in `deleteAfterPrecheck` covers only the TOCTOU window for a sole root added between check and
   *  delete; any other reference added in that window has no DB backstop (accepted, documented in the design). */
  def delete(sourceId: DataSourceId, user: AuthenticatedUser): Future[Either[DataSourceDeleteError, Unit]] =
    dataSourceRepo.findByIdOwned(sourceId, user).flatMap {
      case None =>
        Future.successful(Left(DataSourceDeleteError.plain(ServiceError.NotFound("Data source not found"))))
      case Some(source) =>
        dataSourceRepo.findReferences(sourceId, user).flatMap { refs =>
          if (!refs.isEmpty)
            Future.successful(Left(DataSourceDeleteError.conflict(referenceConflict(source, refs))))
          else
            deleteAfterPrecheck(sourceId, user, source)
        }
    }

  /** Extracted from `delete` (HEL-974): the actual delete, run once the any-reference check has cleared. */
  private def deleteAfterPrecheck(sourceId: DataSourceId, user: AuthenticatedUser, source: DataSource): Future[Either[DataSourceDeleteError, Unit]] = {
    // HEL-1434: the row goes FIRST; the object is removed only once the row delete succeeded, so a failing row delete
    // (the zero-root race below, or any other failure) leaves the row AND its file. The queue (V128) also enqueues the
    // key; the drain's later delete finds nothing, which is harmless.
    dataSourceRepo.delete(source.id, user).flatMap(deleted => if (deleted) { SqlPoolRegistry.default.evict(source.id); deleteBackingObject(source) } else Future.unit).map { _ =>
      audit("data_source.delete", Some(source.id.value), user)
      Right(())
    }.recover {
      case ex: PSQLException if isZeroRootViolation(ex) =>
        // HEL-1252 C2: the trigger text embeds the orphaned pipeline ids, which may be hidden from this caller --
        // log the source id and SQLSTATE only, never `ex` or its message.
        log.warn(s"DataSourceService.delete: race-path P0001 for source ${sourceId.value} (SQLSTATE ${ex.getSQLState}), mapping to conflict")
        Left(DataSourceDeleteError.conflict(referenceConflict(source, SourceReferences(Vector.empty, 1, Vector.empty, 0))))
    }.flatMap {
      // HEL-1497: chained OUTSIDE the zero-root `.recover` above so a cleanup problem can never be mapped to that
      // conflict; `removeUnadoptedConnector` cannot fail, and the outcome is the source delete's, unchanged.
      case right @ Right(_) => removeUnadoptedConnector(source, user).map(_ => right)
      case left             => Future.successful(left)
    }
  }

  /** HEL-1434: the stored object of a deleted csv/text/pdf/image source; never fails (best effort, the queue is the backstop). */
  private def deleteBackingObject(source: DataSource): Future[Unit] = {
    val path = source match {
      case c: CsvSource   => Some(c.config.path)
      case t: TextSource  => Some(t.config.path)
      case p: PdfSource   => Some(p.config.path)
      case i: ImageSource => Some(i.config.path)
      case _              => None
    }
    path.fold(Future.unit)(p => deleteStoredObject(p, "DataSourceService.delete").map(_ => ()))
  }

  /** HEL-1497 (Q1-Q3): after the SOURCE is gone (the dependents guard would refuse while it still references the
   *  Connector), removes the `rest_api` source's auto-created Connector if it is still unadopted and unreferenced.
   *  Awaited so the response follows the cleanup; never fails; skipped when no `ConnectorRepository` is wired. */
  private def removeUnadoptedConnector(source: DataSource, user: AuthenticatedUser): Future[Unit] =
    source match {
      case rest: RestSource if connectorCleanup != null =>
        Try(UUID.fromString(rest.config.connectorId)).toOption match {
          case Some(_) =>
            connectorCleanup
              .deleteIfUnadoptedImplicit(ConnectorId(rest.config.connectorId), user, s"DataSourceService.delete(source ${source.id.value})")
              .map(_ => ())
          case None =>
            log.warn(s"DataSourceService.delete: source ${source.id.value} has a non-UUID connector id, skipping connector cleanup")
            Future.unit
        }
      case _ => Future.unit
    }

  /** Task 3.2's defensive mapping: matches on SQLSTATE `P0001` (`raise_exception`) PLUS the
   *  `hel913_prevent_zero_root_pipelines` message signature, never on message text alone --
   *  a bare `P0001` could be raised by an unrelated future trigger, and matching only that would
   *  silently swallow it as this specific conflict. */
  private def isZeroRootViolation(ex: PSQLException): Boolean =
    Option(ex.getSQLState).contains("P0001") &&
      Option(ex.getMessage).exists(_.contains("HEL-913")) &&
      Option(ex.getMessage).exists(_.contains("zero roots"))

  /** HEL-987 evaluation-1.md CR1 / HEL-989 / HEL-1252: `resourceKind`/`resourceId`/`resourceName` identify the
   *  SOURCE being deleted (matching the teardown precedent), never a pipeline or panel. `reason` names each
   *  VISIBLE referencing pipeline and form panel by name and id; resources the caller cannot see are mentioned
   *  only as unnamed counts of RESOURCES (not reference edges) -- no hidden id or name can reach the body,
   *  because `SourceReferences` carries none. The race-path mapping (no lookup result in hand) passes one
   *  hidden pipeline, so its reason stays accurate and non-leaky. */
  private def referenceConflict(source: DataSource, refs: SourceReferences): DataSourceDeleteConflict = {
    // Remediation is tailored to the kinds present (hidden counts included), and the reason is a proper sentence.
    val fixes = Vector(
      if (refs.pipelines.nonEmpty || refs.hiddenPipelineCount > 0) Some("detach it in the pipeline editor") else None,
      if (refs.panels.nonEmpty || refs.hiddenPanelCount > 0) Some("unbind it from the form panel or delete the panel") else None
    ).flatten
    val reason =
      s"This source is still referenced by ${refs.describe}. Remove each reference first (${fixes.mkString(", or ")})."
    DataSourceDeleteConflict(
      resourceKind = "data_source", resourceId = source.id.value, resourceName = source.name,
      reason = reason,
      pipelines = refs.pipelines.map(p => DataSourceDeleteConflictPipeline(p.id, p.name, p.references)),
      panels = refs.panels.map(p => DataSourceDeleteConflictPanel(p.id, p.title, p.dashboardId, p.dashboardName)),
      hiddenPipelineCount = refs.hiddenPipelineCount,
      hiddenPanelCount = refs.hiddenPanelCount
    )
  }
}
