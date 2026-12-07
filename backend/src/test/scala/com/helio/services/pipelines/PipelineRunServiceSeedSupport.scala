package com.helio.services.pipelines

import com.helio.testkit.TempDirectorySupport
import com.helio.testsupport.DatasetRowsTestSupport
import com.helio.domain.engine.SchemaField
import com.helio.domain._
import com.helio.domain.model._
import com.helio.domain.engine.InProcessPipelineEngine
import com.helio.domain.engine.PipelineAnalyzeService.schemaFieldJsonFormat
import com.helio.infrastructure.persistence.pipelines.PipelineStepRepository
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile
import spray.json._
import spray.json.DefaultJsonProtocol._
import java.util.UUID
import scala.concurrent.Future

/** Seeders and fixtures of [[PipelineRunServiceSpec]] and its sibling classes (HEL-1974: moved out of the spec's class body, verbatim
 *  apart from `private` -> `protected`). */
trait PipelineRunServiceSeedSupport extends PipelineRunServiceLifecycleSupport { this: AnyWordSpec with Matchers with TempDirectorySupport =>

  /** HEL-905: chains onto the pipeline's CURRENT trunk-last node (mirrors what production
   *  step-creation always does via `spliceInsertAtInternal`, e.g. `PipelineService.addStep`) --
   *  a drop-in replacement for this file's prior use of the owner-scoped `PipelineStepRepository
   *  .insert`, which (per its own doc comment) has "zero live callers today (test-only)" and
   *  appends every step as a ROOT-level SIBLING at an incrementing `position`. Under the flat
   *  pre-tree-walk engine that coincidentally still ran in position order; under the tree-walk
   *  engine, a second such sibling (`position = 1`) is a `position >= 1` edge off the root --
   *  i.e. a DISCONNECTED TAIL evaluated from the source frame, not a trunk continuation. Same
   *  signature as `PipelineStepRepository.insert` so every existing `insertStep(...)` call
   *  site becomes `insertStep(...)` with no other change. */
  protected def insertStep(pipelineId: PipelineId, kind: String, config: Any, user: AuthenticatedUser, enabled: Boolean = true): Future[PipelineStep] = {
    val existing = await(stepRepo.listByPipelineInternal(pipelineId))
    val parent   = stepRepo.trunkOf(existing).lastOption.map(_.id)
    stepRepo.insertInternal(pipelineId, kind, config, enabled, parent, explicitRootId = None)
  }

  /** HEL-905: seeds an Output at the pipeline's CURRENT trunk-last node (or root, if no steps
   *  exist yet) so that node becomes "materialized" (design.md Decision 3/4) -- required for
   *  `node_snapshots`/`outputs.schema` writes to fire at all under the tree walk's new
   *  materialized-node-only persistence gate. Call AFTER every step for the test has been added
   *  (mirrors `snapshotRows`'s own "resolve the CURRENT trunk-last step at call time"
   *  discipline). */
  protected def seedOutputAtTrunkLast(pipelineId: PipelineId): OutputId = {
    val existing = await(stepRepo.listByPipelineInternal(pipelineId))
    val nodeId   = stepRepo.trunkOf(existing).lastOption.map(_.id)
    await(outputRepo.insertInternal(pipelineId, nodeId, dummyUser.id, "test-output", OutputKind.Table, explicitRootId = None, actor = AuthenticatedUser(dummyUser.id))).id
  }

  /** HEL-904 task 4.1: the surviving row-materialization read -- `node_snapshots`
   *  keyed by `(pipelineId, trunkLastStepId)` -- replacing the retired
   *  `dataTypeRowRepo.listRows(outputDataTypeId)`. Resolves the CURRENT
   *  trunk-last step at call time (mirrors `PipelineRunSucceededWrites.
   *  onUnblockedRunSuccess`'s own `trunkLastStepIdFut` derivation), since a
   *  test may add a step between two `service.submit` calls. */
  protected def snapshotRows(pid: PipelineId): Vector[JsObject] = {
    val steps = await(stepRepo.listByPipelineInternal(pid))
    val trunkLastStepId = stepRepo.trunkOf(steps).lastOption.map(_.id.value)
    await(nodeSnapshotRepo.listRows(pid.value, trunkLastStepId, explicitRootId = None))
  }

  protected val dummyUser = AuthenticatedUser(UserId("00000000-0000-0000-0000-000000000001"))


  protected def seedDsWithData(): String = {
    import PostgresProfile.api._
    val dsId = UUID.randomUUID().toString
    val dsConfig = """{"columns":[{"name":"name","type":"string"},{"name":"score","type":"double"}],"rows":[["alice",42.0],["bob",37.0]]}"""
    // HEL-1074: row content lives in `dataset_rows`/`dataset_schema`, not `config` (unused/
    // cleared post-migration) -- seeded via the shared helper so every one of the "dozens of
    // tests" (see comment below) that read this source's 2 rows via a real pipeline run see them.
    await(db.run(DBIO.seq(
      sqlu"""INSERT INTO data_sources
        (id, name, source_type, config, owner_id, created_at, updated_at)
        VALUES ($dsId, 'ds-with-data', 'dataset', '{}',
          '00000000-0000-0000-0000-000000000001', now(), now())""",
      DatasetRowsTestSupport.seedActionsFromRaw(dsId, dsConfig)
    )))
    dsId
  }

  // HEL-888 (task 4.1's materialised-rows half): a third row with a NULL `score`,
  // covering the null-operand case AC3 names alongside divide-by-zero.
  // `seedDsWithData` above is used by dozens of tests expecting exactly 2 rows
  // (`alice`/`bob`), so this is a separate seed rather than a mutation of it.
  protected def seedDsWithDataIncludingNullScore(): String = {
    import PostgresProfile.api._
    val dsId = UUID.randomUUID().toString
    val dsConfig = """{"columns":[{"name":"name","type":"string"},{"name":"score","type":"double"}],"rows":[["alice",42.0],["bob",37.0],["carol",null]]}"""
    await(db.run(DBIO.seq(
      sqlu"""INSERT INTO data_sources
        (id, name, source_type, config, owner_id, created_at, updated_at)
        VALUES ($dsId, 'ds-with-null-score', 'dataset', '{}',
          '00000000-0000-0000-0000-000000000001', now(), now())""",
      DatasetRowsTestSupport.seedActionsFromRaw(dsId, dsConfig)
    )))
    dsId
  }

  /** HEL-758: seeds a `rest_api` DataSource whose config's `url` is one of
   *  `stubConnector`'s two keyed outcomes (`RestSuccessUrl`/`RestFailureUrl`). */
  protected def seedRestDs(url: String): String = seedRestDsNamed(url, "ds-rest")

  // HEL-861 (evaluation-1 item 3): a distinctly-named variant — `seedRestDs` above always names
  // its source `'ds-rest'`, which would collapse multiple sources into one dedupe key and hide
  // an order regression. Needed only by the multi-source order-pinning test.
  protected def seedRestDsNamed(url: String, name: String): String = {
    import PostgresProfile.api._
    val dsId     = UUID.randomUUID().toString
    val dsConfig = s"""{"connectorId":"$url"}"""
    await(db.run(sqlu"""INSERT INTO data_sources
      (id, name, source_type, config, owner_id, created_at, updated_at)
      VALUES ($dsId, $name, 'rest_api', $dsConfig,
        '00000000-0000-0000-0000-000000000001', now(), now())"""))
    dsId
  }

  /** HEL-758: seeds a `sql` DataSource targeting the file's own embedded
   *  Postgres — `port = embeddedPostgres.getPort` is reachable, `port = 1`
   *  (mirrors `PipelineApplyProposalRollbackSpec`'s existing pattern) fails
   *  fast and deterministically. */
  protected def seedSqlDs(port: Int): String = {
    import PostgresProfile.api._
    val dsId = UUID.randomUUID().toString
    val dsConfig =
      s"""{"dialect":"postgresql","host":"localhost","port":$port,"database":"postgres",
         |"user":"postgres","password":"postgres","query":"SELECT 1 AS one","tlsMode":"insecure"}""".stripMargin
    await(db.run(sqlu"""INSERT INTO data_sources
      (id, name, source_type, config, owner_id, created_at, updated_at)
      VALUES ($dsId, 'ds-sql', 'sql', $dsConfig,
        '00000000-0000-0000-0000-000000000001', now(), now())"""))
    dsId
  }

  /** HEL-862: seeds a `csv` DataSource carrying `sourceUrl`, exercising the
   *  same encode shape `DataSourceConfigCodec.encodeCsv` produces for a
   *  URL-backed CSV source. */
  protected def seedCsvUrlDs(url: String): String = {
    import PostgresProfile.api._
    val dsId     = UUID.randomUUID().toString
    val dsConfig = s"""{"path":"csv/$dsId.csv","sourceUrl":"$url"}"""
    await(db.run(sqlu"""INSERT INTO data_sources
      (id, name, source_type, config, owner_id, created_at, updated_at)
      VALUES ($dsId, 'ds-csv-url', 'csv', $dsConfig,
        '00000000-0000-0000-0000-000000000001', now(), now())"""))
    dsId
  }

  /** HEL-881: seeds a `text` DataSource carrying `sourceUrl`, mirroring
   *  `seedCsvUrlDs` — the generalised counterpart proving the shared seam
   *  (design.md Decision 2) covers text/pdf/image the same way it covers csv. */
  protected def seedTextUrlDs(url: String): String = {
    import PostgresProfile.api._
    val dsId     = UUID.randomUUID().toString
    val dsConfig = s"""{"path":"text/$dsId.txt","sourceUrl":"$url"}"""
    await(db.run(sqlu"""INSERT INTO data_sources
      (id, name, source_type, config, owner_id, created_at, updated_at)
      VALUES ($dsId, 'ds-text-url', 'text', $dsConfig,
        '00000000-0000-0000-0000-000000000001', now(), now())"""))
    dsId
  }

  // HEL-913 task 5.8: a second, genuinely different DataSource (different columns/rows/row
  // count from `seedDsWithData`'s alice/bob) -- proving root isolation needs two roots whose
  // data can't accidentally look alike.
  protected def seedDsWithOtherData(): String = {
    import PostgresProfile.api._
    val dsId = UUID.randomUUID().toString
    val dsConfig = """{"columns":[{"name":"city","type":"string"}],"rows":[["berlin"],["madrid"],["oslo"]]}"""
    await(db.run(DBIO.seq(
      sqlu"""INSERT INTO data_sources
        (id, name, source_type, config, owner_id, created_at, updated_at)
        VALUES ($dsId, 'ds-other-data', 'dataset', '{}',
          '00000000-0000-0000-0000-000000000001', now(), now())""",
      DatasetRowsTestSupport.seedActionsFromRaw(dsId, dsConfig)
    )))
    dsId
  }

  // HEL-913 task 5.8: appends a second root to an already-seeded pipeline (`seedPipeline`
  // always creates exactly root 0). Raw SQL against the embedded superuser connection (bypasses
  // RLS, matching every other raw-SQL seed helper in this file) rather than
  // `PipelineRootRepository.add`, since these fixture pipelines carry no real owner ACL setup.
  protected def addSecondRoot(pipelineId: PipelineId, dsId: String): String = {
    import PostgresProfile.api._
    val rootId = UUID.randomUUID().toString
    await(db.run(sqlu"""INSERT INTO pipeline_roots (id, pipeline_id, data_source_id, position)
      VALUES ($rootId, ${pipelineId.value}, $dsId, 1)"""))
    rootId
  }

  // HEL-970 (design.md D5 fact 1, task 3.4a fixture requirement (i)): a static source whose
  // columns/rows are caller-supplied, so a cross-root test can seed two DataSources with
  // DISTINGUISHABLE data (rather than `seedDsWithData`'s fixed alice/bob rows, which would make
  // the two roots indistinguishable and the corrupted-narrowed-`roots` implementation pass by
  // accident).
  protected def seedStaticDs(columns: Vector[(String, String)], rows: Vector[Vector[String]]): String = {
    import PostgresProfile.api._
    val dsId = UUID.randomUUID().toString
    val columnsJson = columns.map { case (name, typ) => s"""{"name":"$name","type":"$typ"}""" }.mkString("[", ",", "]")
    val rowsJson    = rows.map(_.map(v => "\"" + v + "\"").mkString("[", ",", "]")).mkString("[", ",", "]")
    val dsConfig    = s"""{"columns":$columnsJson,"rows":$rowsJson}"""
    await(db.run(DBIO.seq(
      sqlu"""INSERT INTO data_sources
        (id, name, source_type, config, owner_id, created_at, updated_at)
        VALUES ($dsId, 'ds-static', 'dataset', '{}',
          '00000000-0000-0000-0000-000000000001', now(), now())""",
      DatasetRowsTestSupport.seedActionsFromRaw(dsId, dsConfig)
    )))
    dsId
  }

  protected def seedPipeline(dsId: String): PipelineId = {
    import PostgresProfile.api._
    val pid  = UUID.randomUUID().toString
    val dtId = UUID.randomUUID().toString
    await(db.run(DBIO.seq(
      
      sqlu"""INSERT INTO pipelines (id, name, created_at, updated_at) VALUES ($pid, 'pipe', now(), now())""",
      sqlu"""INSERT INTO pipeline_roots (id, pipeline_id, data_source_id, position) VALUES ($pid, $pid, $dsId, 0)"""
    )))
    PipelineId(pid)
  }

  /** HEL-462/HEL-904 task 4.1: writes the source's OWN `inferred_schema` column directly (the
   *  baseline-capture read path `PipelineRunSucceededWrites.onUnblockedRunSuccess` uses now,
   *  `dataSourceRepo.findByIdOwned(...).inferredSchema` — no companion DataType exists anymore)
   *  — `seedPipeline`/`seedDsWithData` alone leave the source's `inferred_schema` empty.
   *  `schemaJson` is a `Vector[SchemaField]`-shaped JSON array (`{"name", "dataType"}` per entry,
   *  NOT the old `DataField` 4-field shape). Returns `dsId` (for `updateSourceInferredSchema`
   *  below, so both helpers share one "the id to re-target" convention). */
  protected def seedSourceDataType(dsId: String, schemaJson: String): String = {
    import PostgresProfile.api._
    await(db.run(sqlu"UPDATE data_sources SET inferred_schema = $schemaJson::jsonb WHERE id = $dsId"))
    dsId
  }

  /** Simulates a source re-inference (`SourceService.refresh`) changing the source's OWN
   *  `inferred_schema` column in place — drift scenarios update this row, matching
   *  `upsertInferredSchema`'s own overwrite (not append) semantics. */
  protected def updateSourceDataTypeFields(dsId: String, schemaJson: String): Unit = {
    import PostgresProfile.api._
    await(db.run(sqlu"UPDATE data_sources SET inferred_schema = $schemaJson::jsonb WHERE id = $dsId"))
  }

  /** Grants `role` on `pipelineId` to a freshly-created user, returning that
   *  user's `AuthenticatedUser` (HEL-279 sharing model). */
  protected def seedGrantee(pipelineId: PipelineId, role: String): AuthenticatedUser = {
    import PostgresProfile.api._
    val granteeId = UUID.randomUUID().toString
    await(db.run(DBIO.seq(
      sqlu"""INSERT INTO users (id, email, display_name, created_at, updated_at)
               VALUES ($granteeId::uuid, ${"grantee-" + granteeId + "@test"}, 'Grantee', now(), now())""",
      sqlu"""INSERT INTO resource_permissions (resource_type, resource_id, grantee_id, role, created_at)
               VALUES ('pipeline', ${pipelineId.value}, $granteeId::uuid, $role, now())"""
    )))
    AuthenticatedUser(UserId(granteeId))
  }

  /** HEL-891 (task 1.1, fixture (ii)): an `ImageSource` data source backed by a real on-disk PNG
   *  -- `InProcessPipelineEngine.loadImageRowFromBytes` is the sole producer of a nested
   *  `Map[String, Any]` row value (design D2a), and this is the only source kind that reaches
   *  it. Mirrors `PipelineRunRoutesSupport.seedDsImage`. */
  protected def seedDsImage(): String = {
    import PostgresProfile.api._
    val tmp = newTempFile("helio-pipeline-run-service-image-", ".png").toFile
    val image = new java.awt.image.BufferedImage(3, 2, java.awt.image.BufferedImage.TYPE_INT_RGB)
    javax.imageio.ImageIO.write(image, "png", tmp)

    val dsId     = UUID.randomUUID().toString
    val dsConfig = s"""{"path":"${tmp.getAbsolutePath}"}"""
    await(db.run(sqlu"""INSERT INTO data_sources
      (id, name, source_type, config, owner_id, created_at, updated_at)
      VALUES ($dsId, 'ds-image', 'image', $dsConfig,
        '00000000-0000-0000-0000-000000000001', now(), now())"""))
    dsId
  }

  protected def countAssertionRows(): Int = {
    import PostgresProfile.api._
    await(db.run(sql"SELECT COUNT(*) FROM pipeline_run_assertions".as[Int].head))
  }

  protected val passingAssertRule = AssertRule("notNull", Some("name"), JsObject.empty, "error")

  // HEL-570: `seedDsWithData` always produces exactly 2 rows (alice, bob) —
  // a dataset-level `rowCountMax` rule with `count = 1` fails deterministically
  // regardless of column values, independent of the notNull-style fixtures above.
  protected val blockingErrorRule = AssertRule("rowCountMax", None, JsObject("count" -> JsNumber(1)), "error")
  protected val nonBlockingWarnRule = AssertRule("rowCountMax", None, JsObject("count" -> JsNumber(1)), "warn")

  /** A step whose `evaluate` throws synchronously — `StringOpsStep.apply`
   *  requires `pattern` for `extractRegex` and throws `IllegalArgumentException`
   *  when it's absent. Scala's `Future.flatMap` catches a synchronous
   *  exception thrown by the function it's given and turns it into a failed
   *  `Future`, which is exactly the mid-pipeline-failure scenario this
   *  ticket's persistence path must survive. */
  protected val failingStepConfig = StringOpsConfig(
    operation = "extractRegex", field = "name", outputColumn = "out",
    pattern = None, separator = None, index = None, fields = None
  )
}
