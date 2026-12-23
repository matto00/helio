package com.helio.infrastructure.persistence.pipelines

import com.helio.domain.model._
import com.helio.infrastructure.persistence.sources.StoredSchemaTypeWarnings
import slick.jdbc.PostgresProfile.api._

import java.time.Instant
import java.util.UUID
import scala.concurrent.Future

private[pipelines] trait PipelineLastRunOps { self: PipelineRepository =>

  import PipelineRepository._

  /** The cadence definition (kind, expression, enabled, timezone) of a pipeline's schedule, for the patch-set stale
    * check (HEL-1458): a schedule is deleted with its pipeline, so a delete must notice one changed since the preview.
    * Privileged (`withSystemContext`) and unscoped by owner: the only caller has already resolved the pipeline as the
    * caller's own. `next_run_at`/`last_run_at` are tick-maintained and deliberately not returned. */
  def findScheduleDefinitionInternal(id: PipelineId): Future[Option[(String, String, Boolean, String)]] =
    ctx.withSystemContext(findScheduleDefinitionAction(id))

  /** [[findScheduleDefinitionInternal]] as a composable `DBIO` (HEL-1629). */
  def findScheduleDefinitionAction(id: PipelineId): DBIO[Option[(String, String, Boolean, String)]] =
    TableQuery[PipelineScheduleRepository.PipelineScheduleTable]
      .filter(_.pipelineId === id.value)
      .map(r => (r.kind, r.expression, r.enabled, r.timezone))
      .result
      .headOption

  /** Owner-scoped post-run housekeeping. Returns silently if no owned row
    * matches — keeps the run-lifecycle path resilient when the pipeline is
    * deleted mid-run. */
  def updateLastRun(
      id: PipelineId,
      status: String,
      at: Instant,
      rowCount: Option[Long],
      user: AuthenticatedUser,
      // HEL-873 (design.md Decision 3): no default -- written in the SAME statement as
      // `rowCount` so the pair can never be written apart (the pair-drift the design explicitly
      // guards against). `None` is the not-recorded state; a real run passes `Some(...)`.
      truncated: Option[Boolean],
      // HEL-1579 (design.md D9): written in the SAME statement as `rowCount`/`truncated`. Defaults to `None` = "not
      // recorded", which is what every failed/blocked/Spark path must write (the column is cleared, never left stale).
      stepRowCountsJson: Option[String] = None
  ): Future[Unit] = {
    val ownerUuid = UUID.fromString(user.id.value)
    ctx.withUserContext(user.id.value)(
      pipelinesTable
        .filter(r => r.id === id.value && r.ownerId === ownerUuid)
        .map(r => (r.lastRunStatus, r.lastRunAt, r.lastRunRowCount, r.lastRunTruncated, r.lastRunStepRowCounts, r.updatedAt))
        .update((Some(status), Some(at), rowCount, truncated, stepRowCountsJson, at))
    ).map(_ => ())
  }

  // HEL-904 task 2.10: `setOutputDataTypeIdInternalForTest`/
  // `findOutputDataTypeIdInternal` removed outright -- `pipelines.
  // output_data_type_id` is dropped (V94), and both methods had zero
  // production callers (dead since section 4.1) plus only vestigial test
  // callers that never actually depended on their effect (see
  // execution-progress.md cycle 26).

  // HEL-904 task 4.1: `findLastRunAtByOutputDataTypeId` removed outright —
  // its only caller (`PublicDashboardRoutes`'s per-panel `dataAsOf` lookup)
  // was removed in the same task since no panel carries a `dataTypeId`
  // binding anymore.

  /** ACL-bypassing variant of [[updateLastRun]] for the privileged Spark
    * driver path. The pipeline ACL was already checked at submit time; the
    * background driver does not carry a request-bound user. */
  def updateLastRunInternal(
      id: PipelineId,
      status: String,
      at: Instant,
      // HEL-873 (evaluation-1.md non-blocking suggestion): no default on `truncated`, mirroring
      // `updateRunTerminalInternal`'s identical no-default discipline on the sibling table -- a
      // forgotten call site must fail to compile rather than silently write NULL to a terminal
      // row. `rowCount` keeps its pre-existing default (unrelated to this ticket's invariant).
      rowCount: Option[Long] = None,
      truncated: Option[Boolean],
      stepRowCountsJson: Option[String] = None
  ): Future[Unit] =
    ctx.withSystemContext(
      pipelinesTable
        .filter(_.id === id.value)
        .map(r => (r.lastRunStatus, r.lastRunAt, r.lastRunRowCount, r.lastRunTruncated, r.lastRunStepRowCounts, r.updatedAt))
        .update((Some(status), Some(at), rowCount, truncated, stepRowCountsJson, at))
    ).map(_ => ())

  /** Owner-scoped baseline write (HEL-462). Persists the source schema
    * captured on a successful run as raw JSON text — `schemaJson` is the
    * already-serialized `Vector[SchemaField]` from `PipelineSchemaDrift`.
    * Targeted `.map(...).update(...)` projection, mirroring `updateLastRun` —
    * `last_source_schema` is deliberately kept off the `*` projection /
    * `Pipeline` domain model (design D2). Returns silently if no owned row
    * matches, same resilience convention as `updateLastRun`. */
  def updateLastSourceSchema(id: PipelineId, schemaJson: String, user: AuthenticatedUser): Future[Unit] = {
    val ownerUuid = UUID.fromString(user.id.value)
    ctx.withUserContext(user.id.value)(
      pipelinesTable
        .filter(r => r.id === id.value && r.ownerId === ownerUuid)
        .map(_.lastSourceSchema)
        .update(Some(schemaJson))
    ).map(_ => ())
  }

  /** HEL-1503: the privileged counterpart of [[updateLastSourceSchema]] for an EDITOR grantee's successful run, whose
    * owner-scoped write would touch 0 rows. Keys on the already-authorized pipeline id; same resilience convention
    * (silent when the row is gone). */
  def updateLastSourceSchemaInternal(id: PipelineId, schemaJson: String): Future[Unit] =
    // withSystemContext: the editor is not the pipeline owner, so the owner-scoped write cannot apply; bypass is
    // correct because the run was admitted by insertGranteeRunIfUnderOwnerCap's in-transaction re-authorization
    // and the write is keyed on that run's pipeline id (HEL-1503 D1).
    ctx.withSystemContext(
      pipelinesTable.filter(_.id === id.value).map(_.lastSourceSchema).update(Some(schemaJson))
    ).map(_ => ())

  /** HEL-2215 D8: the schema-drift baseline copied in ONE statement from the pipeline owner's view of the source (a source the owner does not own, or
    * that is missing, gives `[]`), normalised exactly as `schemaFieldJsonFormat` reading and `compactPrint` writing would: legacy types `number`/`double`
    * to `float`, `long` to `integer`, `date` to `timestamp`; a type outside `DataFieldType.CanonicalWireValues` to `string`; only `name`, `type` and a
    * boolean `nullable` kept, in element order. A stored column that is not an array of objects with a string `name` and `type` writes nothing (the
    * old path's parse failure). `ownerRun` is the owner's own run (user context, the owner-scoped write of [[updateLastSourceSchema]]); otherwise an
    * editor's admitted run writes privileged, as [[updateLastSourceSchemaInternal]] does. No stored column is read into the backend. */
  def copyLastSourceSchemaBaseline(id: PipelineId, sourceId: DataSourceId, sourceOwner: UserId, ownerRun: Option[AuthenticatedUser]): Future[Unit] = {
    val ownerText = sourceOwner.value
    val canonical = DataFieldType.CanonicalWireValues.map(v => s"'$v'").mkString(",")
    val anyOwner   = ownerRun.isEmpty
    val writerText = ownerRun.map(_.id.value).getOrElse(ownerText)
    val update =
      sqlu"""WITH src AS (SELECT inferred_schema AS s FROM data_sources WHERE id = ${sourceId.value} AND owner_id = ${ownerText}::uuid),
            ok AS (SELECT s FROM src WHERE jsonb_typeof(s) = 'array' AND NOT EXISTS (
              SELECT 1 FROM jsonb_array_elements(s) e(v) WHERE jsonb_typeof(v) <> 'object'
                OR jsonb_typeof(v->'name') IS DISTINCT FROM 'string' OR jsonb_typeof(v->'type') IS DISTINCT FROM 'string')),
            norm AS (SELECT COALESCE((SELECT jsonb_agg(
                jsonb_build_object('name', e.v->'name', 'type', CASE WHEN x.c IN (#$canonical) THEN x.c ELSE 'string' END)
                || CASE WHEN jsonb_typeof(e.v->'nullable') = 'boolean' THEN jsonb_build_object('nullable', e.v->'nullable') ELSE '{}'::jsonb END
                ORDER BY e.ord)
              FROM jsonb_array_elements((SELECT s FROM ok)) WITH ORDINALITY e(v, ord),
              LATERAL (SELECT CASE e.v->>'type' WHEN 'number' THEN 'float' WHEN 'double' THEN 'float' WHEN 'long' THEN 'integer'
                              WHEN 'date' THEN 'timestamp' ELSE e.v->>'type' END AS c) x), '[]'::jsonb) AS s)
            UPDATE pipelines p SET last_source_schema = CASE WHEN EXISTS (SELECT 1 FROM src) THEN (SELECT s FROM norm) ELSE '[]'::jsonb END
            WHERE p.id = ${id.value} AND (${anyOwner} OR p.owner_id = ${writerText}::uuid) AND (NOT EXISTS (SELECT 1 FROM src) OR EXISTS (SELECT 1 FROM ok)) """
    // the unknown-type WARN the parse of the stored column used to log (D8), from the elements the database reports (name and raw type only)
    val withWarn = StoredSchemaTypeWarnings.offenders(sourceId.value, Some(ownerText)).flatMap { found =>
      StoredSchemaTypeWarnings.log(found)
      update
    }
    ownerRun.fold(ctx.withSystemContext(withWarn))(user => ctx.withUserContext(user.id.value)(withWarn)).map(_ => ())
  }

  /** HEL-1516 (design.md D1): the schema-drift baseline keyed by an already-authorized pipeline id, read as the pipeline
    * owner sees it -- the read counterpart of [[updateLastSourceSchemaInternal]]. `None`: no baseline yet, or no such
    * pipeline. */
  def findLastSourceSchemaInternal(id: PipelineId): Future[Option[String]] =
    // withSystemContext: analyze's findByIdShared already confirmed the caller's access to this pipeline; an owner-scoped
    // read would hide the owner's baseline from a grantee (HEL-1516 D1).
    ctx.withSystemContext(
      pipelinesTable.filter(_.id === id.value).map(_.lastSourceSchema).result.headOption
    ).map(_.flatten)

  /** Owner-scoped baseline read (HEL-462). Returns the raw JSON string of the
    * last successful run's source schema, or `None` when the pipeline has no
    * baseline yet (never run successfully) or does not exist / is not owned
    * by the caller. Callers are responsible for parsing. Analyze no longer calls this (HEL-1516: it reads
    * [[findLastSourceSchemaInternal]] so a grantee sees the owner's baseline); it remains the owner's own measurement. */
  def findLastSourceSchema(id: PipelineId, user: AuthenticatedUser): Future[Option[String]] = {
    val ownerUuid = UUID.fromString(user.id.value)
    ctx.withUserContext(user.id.value)(
      pipelinesTable
        .filter(r => r.id === id.value && r.ownerId === ownerUuid)
        .map(_.lastSourceSchema)
        .result
        .headOption
    ).map(_.flatten)
  }
}
