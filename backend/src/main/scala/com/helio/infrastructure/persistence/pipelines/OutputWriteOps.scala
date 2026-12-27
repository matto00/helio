package com.helio.infrastructure.persistence.pipelines

import com.helio.infrastructure.persistence.SqlTextArrays.setTextArray
import com.helio.infrastructure.persistence.panels.PanelRowLocks
import com.helio.domain.engine.SchemaField
import com.helio.domain.engine.PipelineAnalyzeService.schemaFieldJsonFormat
import com.helio.domain.model._
import slick.jdbc.PostgresProfile.api._
import spray.json._
import spray.json.DefaultJsonProtocol._

import java.time.Instant
import java.util.UUID
import scala.concurrent.Future

private[pipelines] trait OutputWriteOps { self: OutputRepository =>

  import OutputRepository._

  /** ACL-bypassing insert. Safe to call only after the caller's pipeline
   *  access has been confirmed by the service layer (mirrors
   *  `PipelineStepRepository.insertInternal`'s contract). */
  def insertInternal(
      pipelineId: PipelineId,
      nodeStepId: Option[PipelineStepId],
      ownerId: UserId,
      name: String,
      kind: OutputKind,
      config: JsObject = JsObject.empty,
      schema: Vector[SchemaField] = Vector.empty,
      tag: Option[String] = None,
      // HEL-913 task 5.8a: names WHICH root a root-bound (`nodeStepId = None`) Output attaches
      // to. Required (no default): `None` auto-resolves the pipeline's first/only root (exactly the
      // Stage-1/2 single-root-compatible behavior); the service layer
      // passes it explicitly once a caller can name a root.
      explicitRootId: Option[PipelineRootId],
      // HEL-1882: the ACTING user, re-checked as pipeline owner or editor right after the pipeline-row lock (a grant revoked or
      // downgraded since the service's check refuses the insert). Required, never defaulted: `ownerId` is the Output's
      // creator, but a caller that forgot the actor would silently skip the re-check.
      actor: AuthenticatedUser
  ): Future[Output] =
    ctx.withSystemContext((locks.lockPipelines(LockSite.OutputCreate, Seq(pipelineId.value)) andThen PipelineWriteAccess.requireAction(pipelineId.value, actor) andThen insertInternalAction(pipelineId, nodeStepId, ownerId, name, kind, config, schema, tag, explicitRootId)).transactionally)

  /** DBIO variant of `insertInternal` above -- extracted (HEL-906 task 3.1, coordinator ruling
   *  D3) so `PipelineService`'s single-call transactional pipeline-creation path can compose this
   *  Output insert into the SAME database transaction as the pipeline row and every step insert,
   *  via `PipelineRepository.runTransactionally`. Public for that cross-repository composition;
   *  same "safe only after pipeline access confirmed" contract as `insertInternal`. */
  def insertInternalAction(
      pipelineId: PipelineId,
      nodeStepId: Option[PipelineStepId],
      ownerId: UserId,
      name: String,
      kind: OutputKind,
      config: JsObject = JsObject.empty,
      schema: Vector[SchemaField] = Vector.empty,
      tag: Option[String] = None,
      explicitRootId: Option[PipelineRootId]
  ): DBIO[Output] = {
    val now = Instant.now()
    val id  = OutputId(UUID.randomUUID().toString)
    for {
      maxPos <- table.filter(_.pipelineId === pipelineId.value).map(_.position).max.result
      position = maxPos.map(_ + 1).getOrElse(0)
      // HEL-913: a root-bound (`nodeStepId = None`) Output needs `root_id` (V98 CHECK); a
      // node-bound Output must NOT carry one (same CHECK is `<>`, not `=>`). `explicitRootId`
      // (task 5.8a), when given, is used AS-IS (the service layer already validated it belongs
      // to this pipeline) instead of auto-resolving the first root.
      rootIdOpt <- (nodeStepId, explicitRootId) match {
        case (None, Some(rid)) => DBIO.successful(Some(rid.value))
        case (None, None)      => firstRootIdAction(pipelineId.value).map(Some(_))
        case (Some(_), _)      => DBIO.successful(None)
      }
      nodeRefRootId = if (nodeStepId.isDefined) None else rootIdOpt.map(PipelineRootId(_))
      output   = Output(id, name, ownerId, NodeRef(pipelineId, nodeStepId, nodeRefRootId), kind, now, now, schema)
      row      = domainToRow(output, config, schema, position, tag, rootIdOpt)
      _       <- table += row
    } yield output
  }

  /** ACL-bypassing schema update -- used by tests (and any future re-analyze path) to update an
   *  Output's derived `{name, type}` schema after creation, mirroring `DataTypeRepository`'s
   *  `update`'s ability to replace `fields` post-creation. */
  def updateSchemaInternal(id: OutputId, schema: Vector[SchemaField]): Future[Unit] =
    ctx.withSystemContext(table.filter(_.id === id.value).map(_.schema).update(schema)).map(_ => ())

  /** ACL-bypassing delete of an Output AND every panel bound to it, in ONE transaction (HEL-1498; was two, with
   *  the cascade unlocked in the second): lock the panel rows in id order ([[PanelRowLocks]]), delete the panels
   *  explicitly -- `RETURNING id`, so the ids actually removed are reported back (`DELETE /api/outputs/:id`) -- then
   *  the Output row (the `panels.output_id` cascade then finds nothing left). Safe to call only after the caller's
   *  ownership of the Output has been confirmed by the service layer. */
  def deleteWithPanelsInternal(id: OutputId, actor: AuthenticatedUser): Future[Vector[PanelId]] = {
    val action = for {
      pipelineId <- table.filter(_.id === id.value).map(_.pipelineId).result.headOption
      _          <- PanelRowLocks.lockForDeletion(outputs = Seq(id.value))
      // HEL-1629 (evidence probe 1.5): lock (3) after (1). A draft save locks an Output's alert rules before the Output
      // itself, and this delete holds the Output first and then cascades into its rules; only taking the pipeline row
      // first, as the save does, serializes the two. HEL-2272: `FOR UPDATE`, so a run's write is not in flight.
      _          <- locks.lockPipelinesForDelete(LockSite.OutputDelete, pipelineId.toSeq)
      // HEL-1707 D5 (R2): still pipeline owner or editor, right after lock (3). An Output already gone has no pipeline to check.
      _          <- pipelineId.fold[DBIO[Unit]](DBIO.successful(()))(pid => PipelineWriteAccess.requireAction(pid, actor))
      removed    <- deleteOutputsCoreAction(Seq(id.value))
    } yield removed.map(PanelId(_))
    ctx.withSystemContext(action.transactionally)
  }

  /** HEL-1720: the patch-set undo's Output delete. Same locks as [[deleteWithPanelsInternal]], then the Output row is locked
   *  `FOR UPDATE` -- which waits for any in-flight panel insert/update that references it (the FK's KEY SHARE lock) and
   *  blocks a later one until this transaction ends -- and the panels still bound to it and (HEL-1811) the alert rules targeting it are re-counted.
   *  `Right(())` when there were none and the Output is deleted; `Left((panels, rules))` (nothing written) when there
   *  were, so undo never deletes a panel or alert rule it did not create. The lock order (panels, dashboards, pipeline, Output) is the one [[deleteWithPanelsInternal]] already uses:
   *  the `FOR UPDATE` only takes earlier the row lock the final `DELETE` takes anyway. */
  def deleteIfUnboundInternal(id: OutputId, actor: AuthenticatedUser): Future[Either[(Int, Int), Unit]] = {
    val action = for {
      pipelineId <- table.filter(_.id === id.value).map(_.pipelineId).result.headOption
      _          <- PanelRowLocks.lockForDeletion(outputs = Seq(id.value))
      _          <- locks.lockPipelinesForDelete(LockSite.OutputDelete, pipelineId.toSeq)
      // HEL-1707 D5 (R2): still pipeline owner or editor, right after lock (3). An Output already gone has no pipeline to check.
      _          <- pipelineId.fold[DBIO[Unit]](DBIO.successful(()))(pid => PipelineWriteAccess.requireAction(pid, actor))
      _          <- sql"SELECT 1 FROM outputs WHERE id = ${id.value} FOR UPDATE".as[Int]
      bound      <- sql"SELECT count(*) FROM panels WHERE output_id = ${id.value}".as[Int].head
      rules      <- sql"SELECT count(*) FROM alert_rules WHERE target_output_id = ${id.value}".as[Int].head
      result     <- if (bound > 0 || rules > 0) DBIO.successful(Left((bound, rules))) else deleteOutputsCoreAction(Seq(id.value)).map(_ => Right(()))
    } yield result
    ctx.withSystemContext(action.transactionally)
  }

  /** The lock-free delete core (HEL-1629 task 2.1): deletes the panels bound to `ids` (reporting their ids, `RETURNING id`),
   *  then the Output rows. The caller holds the locks. */
  def deleteOutputsCoreAction(ids: Seq[String]): DBIO[Vector[String]] =
    if (ids.isEmpty) DBIO.successful(Vector.empty)
    else
      for {
        removed <- sql"DELETE FROM panels WHERE output_id = ANY($ids) RETURNING id".as[String]
        _       <- table.filter(_.id.inSet(ids)).delete
      } yield removed.toVector
}
