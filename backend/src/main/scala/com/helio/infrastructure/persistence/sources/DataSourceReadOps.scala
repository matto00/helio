package com.helio.infrastructure.persistence.sources

import com.helio.domain.engine.PipelineAnalyzeService.schemaFieldJsonFormat
import com.helio.domain.model._
import slick.jdbc.PostgresProfile.api._
import spray.json._
import spray.json.DefaultJsonProtocol._

import java.time.Instant
import java.util.UUID
import scala.concurrent.Future

private[sources] trait DataSourceReadOps { self: DataSourceRepository =>

  import DataSourceRepository._

  /** Owner-scoped, paginated list, optionally exact-matched on `tag` (HEL-366
   *  tasks.md 2.5). `tag = None` is the pre-existing unfiltered behavior. */
  def findAll(ownerId: UserId, page: Page, tag: Option[String] = None): Future[PagedResult[DataSource]] = {
    val ownerUuid = UUID.fromString(ownerId.value)
    val baseQuery = tag match {
      case Some(t) => table.filter(r => r.ownerId === ownerUuid && r.tag === t)
      case None    => table.filter(_.ownerId === ownerUuid)
    }
    val countAction = baseQuery.length.result
    // HEL-1022: the UI column is labeled "Updated", not "Created" -- sort on the field the
    // header actually names so an edited (not just newly-created) source sorts to the top.
    val sliceAction = baseQuery.sortBy(_.updatedAt.desc).drop(page.offset).take(page.limit).result
    ctx.withUserContext(ownerId.value)(
      for {
        total <- countAction
        rows  <- sliceAction
      } yield PagedResult(rows.map(rowToDomain).toVector, total, page.offset, page.limit)
    )
  }

  /** HEL-1258: ids of every data source the caller owns, no paging -- the id set the "Used by" reference
   *  summary is computed for. User context (RLS-honouring) PLUS the explicit `owner_id` predicate, the same
   *  scoping as [[findAll]], so it can never name a source the caller does not own. Projects only `id`. */
  def findOwnedIds(ownerId: UserId): Future[Set[String]] = {
    val ownerUuid = UUID.fromString(ownerId.value)
    ctx.withUserContext(ownerId.value)(table.filter(_.ownerId === ownerUuid).map(_.id).result).map(_.toSet)
  }

  /** Privileged unscoped read — no ACL check.
   *
   *  Permitted callers:
   *  - `ResourceTypeRegistry` resolver (resolves owner FOR the ACL check)
   *  - `PipelineRunService.submit` / `previewStep` (pipeline ACL is the gate)
   *  - `SparkJobSubmitter.applyStep` (JoinStep, background privileged path)
   *  - `InProcessPipelineEngine` step execution (ditto) */
  def findByIdInternal(id: DataSourceId): Future[Option[DataSource]] =
    ctx.withSystemContext(table.filter(_.id === id.value).result.headOption)
      .map(_.map(rowToDomain))

  /** HEL-1625: [[findByIdOwned]] for a set of ids in ONE statement -- the same user context and the same
   *  `owner_id` predicate, so a source the caller does not own is simply absent (indistinguishable from unknown).
   *  `data_sources.id` is `TEXT` and ids are compared as text, so any string is accepted (a malformed or
   *  differently-cased id simply matches nothing). Keyed by the id as stored. */
  def findByIdsOwned(ids: Set[DataSourceId], user: AuthenticatedUser): Future[Map[DataSourceId, DataSource]] =
    if (ids.isEmpty) Future.successful(Map.empty)
    else {
      val ownerUuid = UUID.fromString(user.id.value)
      val idStrings = ids.map(_.value)
      ctx.withUserContext(user.id.value)(
        table.filter(r => r.id.inSet(idStrings) && r.ownerId === ownerUuid).result
      ).map(_.map(rowToDomain).map(d => d.id -> d).toMap)
    }

  /** HEL-2215 D8: [[findByIdInternal]] for a pipeline run's roots, WITHOUT the stored column list (nothing in a run reads a root's `inferredSchema`; a
   *  Sleeper-sized column parses to ~390 MiB). The `DataSource` carries an empty vector. One SQL flag says whether the column is an array of objects with a
   *  string `name` and `type`, exactly when `schemaFieldJsonFormat` reads it; when it is not, this falls back to the full read, which fails in the
   *  column mapper exactly as [[findByIdInternal]] does, so a run over a stored column that does not parse still fails as before. */
  def findByIdForRunInternal(id: DataSourceId): Future[Option[DataSource]] = {
    val shapeOk = sql"""SELECT CASE WHEN jsonb_typeof(inferred_schema) = 'array' THEN NOT EXISTS (
                          SELECT 1 FROM jsonb_array_elements(inferred_schema) e(v)
                          WHERE jsonb_typeof(v) <> 'object' OR jsonb_typeof(v->'name') IS DISTINCT FROM 'string' OR jsonb_typeof(v->'type') IS DISTINCT FROM 'string')
                        ELSE false END
                        FROM data_sources WHERE id = ${id.value}""".as[Boolean].headOption
    ctx.withSystemContext(shapeOk.flatMap {
      case None        => DBIO.successful(None)
      case Some(true) =>
        // the unknown-type WARN the column's parse would have logged (D8): only the offending elements' name and raw type come back
        StoredSchemaTypeWarnings.offenders(id.value, None).flatMap { found =>
          StoredSchemaTypeWarnings.log(found)
          table.filter(_.id === id.value).result.headOption.map(_.map(rowToDomain))
        }
      // HEL-2239 D1: a list that does not map is still selected, explicitly, so the run fails in the column mapper as before.
      case Some(false) =>
        table.filter(_.id === id.value).map(_.inferredSchema).result.headOption.flatMap { columns =>
          table.filter(_.id === id.value).result.headOption.map(_.map(r => DataSourceColumns.attach(rowToDomain(r), columns.getOrElse(Vector.empty))))
        }
    })
  }

  /** HEL-1625: [[findByIdInternal]] for a set of ids in ONE statement -- system context, no owner filter. Same
   *  permitted callers as [[findByIdInternal]] (access to the pipeline that names these ids is already established). */
  def findByIdsInternal(ids: Set[DataSourceId]): Future[Map[DataSourceId, DataSource]] =
    if (ids.isEmpty) Future.successful(Map.empty)
    else {
      val idStrings = ids.map(_.value)
      ctx.withSystemContext(table.filter(_.id.inSet(idStrings)).result)
        .map(_.map(rowToDomain).map(d => d.id -> d).toMap)
    }

  /** HEL-1206 design.md D2/D6 -- batched `id -> (name, canonical kind)` lookup for provenance: ONE
   *  query for any number of ids, projecting ONLY `id`/`name`/`source_type` so no `config`
   *  (credentials, connector ids, paths) is ever read on this path. An id that no longer exists is
   *  simply absent from the result. Privileged (system context): callers must already have
   *  cleared access to the Output whose chain named these ids. */
  def findNameKindsInternal(ids: Seq[String]): Future[Map[String, (String, String)]] =
    if (ids.isEmpty) Future.successful(Map.empty)
    else
      ctx.withSystemContext(
        table.filter(_.id.inSet(ids.toSet)).map(r => (r.id, r.name, r.sourceType)).result
      ).map(_.map { case (id, name, kind) => id -> (name -> DataSourceKind.canonicalize(kind)) }.toMap)

  /** HEL-265 CS2 seed: owner-scoped read. Introduced here so
    * `PipelineRepository.create` can verify the caller owns the source they
    * bind the new pipeline to. CS3 will broaden adoption across the
    * DataSourceService / SourceService surface and rename the unscoped
    * `findById` to `findByIdInternal`.
    *
    * Returns `None` for rows the caller does not own (existence and
    * authorization are indistinguishable at the API). */
  def findByIdOwned(id: DataSourceId, user: AuthenticatedUser): Future[Option[DataSource]] = {
    val ownerUuid = UUID.fromString(user.id.value)
    ctx.withUserContext(user.id.value)(
      table.filter(r => r.id === id.value && r.ownerId === ownerUuid).result.headOption
    ).map(_.map(rowToDomain))
  }

  /** HEL-1503 (design.md D2): `findByIdOwned` as the given OWNER sees the source, without impersonating the owner's
    * session. System context; the explicit `owner_id` filter reproduces the owner's own view, so a source the owner
    * does not own reads as `None`. Used by the schema-drift baseline capture, which must store what the pipeline
    * owner's analyze compares against whoever submitted the run. */
  def findByIdOwnedByInternal(id: DataSourceId, ownerId: UserId): Future[Option[DataSource]] = {
    val ownerUuid = UUID.fromString(ownerId.value)
    // withSystemContext: the run is already authorized (admitted), and the owner_id filter below is the owner's view.
    ctx.withSystemContext(table.filter(r => r.id === id.value && r.ownerId === ownerUuid).result.headOption)
      .map(_.map(rowToDomain))
  }

  /** HEL-1092 design.md D7: grouped row count for a set of `dataset`-kind sources, for
   *  `PipelineCostEstimator`'s row estimate. One `count(*) ... GROUP BY data_source_id` over
   *  `dataset_rows` rather than N single-source queries. A source with zero rows (or not present
   *  in `ids`'s result) is simply absent from the returned map -- callers should treat a missing
   *  key as `0`, not `None`. Privileged (system context), same pool as `readDatasetRows` -- ACL is
   *  enforced earlier, by the caller resolving `ids` via `findByIdOwned` in the first place. */
  def countDatasetRows(ids: Seq[DataSourceId]): Future[Map[DataSourceId, Long]] =
    if (ids.isEmpty) Future.successful(Map.empty)
    else {
      val rowsTable = TableQuery[DatasetRowTable]
      val idValues  = ids.map(_.value).toSet
      val query = rowsTable
        .filter(r => r.dataSourceId.inSet(idValues))
        .groupBy(_.dataSourceId)
        .map { case (dsId, rows) => (dsId, rows.length) }
      ctx.withSystemContext(query.result).map(_.map { case (dsId, count) => DataSourceId(dsId) -> count.toLong }.toMap)
    }

  /** Read the raw stored `config` JSON for a DatasetSource (or any source).
   *
   *  Privileged: callers are background engine paths (pipeline ACL is the gate
   *  at submission) or system paths without a user context. Bypasses RLS via
   *  the privileged pool, which is correct for these callers. */
  def readRawConfig(id: DataSourceId): Future[Option[String]] =
    ctx.withSystemContext(table.filter(_.id === id.value).map(_.config).result.headOption)

  /** HEL-1796: what a patch-set `dataSource` create wrote, as stored, read right after the create returns on the applier's
   *  own RLS context: the source's `created_at` (one value stamped on the source and on every row it created) and its
   *  declared `dataset_schema` text. `None` when the source is not visible. */
  def readCreatedDatasetStamp(id: DataSourceId, user: AuthenticatedUser): Future[Option[(Instant, Option[String])]] =
    ctx.withUserContext(user.id.value)(
      table.filter(_.id === id.value).map(r => (r.createdAt, r.datasetSchema)).result.headOption
    )

  /** HEL-1252: every persisted reference to `id` (pipeline roots, join/lookup/union secondary inputs,
   *  upsert targets, form-panel bindings) as seen by `user`: visible referencing resources by identity, hidden
   *  ones as unnamed counts. Supersedes HEL-989's roots-only `rootReferences`; see
   *  [[DataSourceReferenceRepository]] for the privileged-read / explicit-visibility contract. */
  def findReferences(id: DataSourceId, user: AuthenticatedUser): Future[DataSourceReferenceRepository.SourceReferences] =
    referenceRepo.find(Set(id.value), user.id.value).map(_.getOrElse(id.value, DataSourceReferenceRepository.SourceReferences(Vector.empty, 0, Vector.empty, 0)))

  /** HEL-1258: [[findReferences]] for a set of ids in ONE finder call (3 queries for any N). */
  def findReferencesFor(ids: Set[String], user: AuthenticatedUser): Future[Map[String, DataSourceReferenceRepository.SourceReferences]] =
    referenceRepo.find(ids, user.id.value)

  /** HEL-822 design.md Decision 5 (revised, skeptic round 4 CR2): the `dependentCount` seam's
   *  real implementation — no `user` parameter, since by the time it runs inside
   *  `ConnectorRepository.delete`, ownership of the Connector has already been verified
   *  (`findByIdOwned`), and a `data_sources` row can only ever be created referencing a
   *  `connectorId` the creating user already owns — so any row whose
   *  `config->>'connectorId'` matches is guaranteed, by construction, to belong to the same
   *  owner. Runs under `ctx.withSystemContext` (the privileged pool) — safe here because it
   *  returns only a count, never row content. */
  def countRestSourcesReferencing(connectorId: ConnectorId): Future[Int] = {
    // JSONB-extract `config->>'connectorId'` — plain Slick (not slick-pg) has no typed JSONB
    // operator over this String-mapped column, so this is a targeted raw-SQL query rather than
    // a Slick query-DSL filter.
    val action = sql"""select count(*) from data_sources
                        where source_type = ${DataSourceKind.RestApi}
                          and config ->> 'connectorId' = ${connectorId.value}""".as[Int].head
    ctx.withSystemContext(action)
  }

  /** HEL-822 design.md Decision 7 (revised, round-3 CR6 — corrects the earlier design's
   *  reference to a non-existent `updateConfig`). Used ONLY by the startup migration
   *  (`RestSourceConnectorMigration`), never by any request-driven path — runs under
   *  `ctx.withSystemContext` (privileged pool, no request-scoped user available), an
   *  explicit, named RLS-context choice for a credential-bearing migration. */
  /** HEL-822: all `rest_api` rows, regardless of owner, raw config — feeds
   *  `RestSourceConnectorMigration`'s startup scan. Privileged (system context); the
   *  migration itself decides per-row whether/how to touch a row (owned,
   *  malformed, already-migrated). */
  def findAllRestApiRawInternal(): Future[Vector[(String, UUID, String, String)]] =
    ctx.withSystemContext(table.filter(_.sourceType === DataSourceKind.RestApi).result)
      .map(_.map(r => (r.id, r.ownerId, r.name, r.config)).toVector)
}
