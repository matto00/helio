package com.helio.api.routes.sources

import com.helio.domain.connectors.SqlSyncMessages
import com.helio.domain.engine.SourceReadLimits
import com.helio.domain.model.{DataSourceId, PipelineId}
import com.helio.infrastructure.persistence.pipelines.{PipelineRepository, PipelineStepRepository}
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.services.pipelines.{LiveScheduleFacts, PipelineCostInputGathering}
import org.apache.pekko.http.scaladsl.model.HttpMethods
import slick.jdbc.PostgresProfile.api._
import spray.json._

import scala.concurrent.ExecutionContext

/** HEL-2279 D2, D10: which requests sync an incremental SQL source and which only look, through the whole route tree. */
class SqlSyncRunSpec extends SqlSyncRouteFixture {

  private def addStep(pipelineId: String, kind: String, config: JsObject, enabled: Boolean = true): String =
    ok(HttpMethods.POST, s"/api/pipelines/$pipelineId/steps", userA,
      Some(JsObject("type" -> JsString(kind), "config" -> config, "enabled" -> JsBoolean(enabled))))
      .asJsObject.fields("id").convertTo[String]

  private def joinWith(sourceId: String): JsObject = JsObject(
    "secondaryInput" -> JsObject("kind" -> JsString("source"), "dataSourceId" -> JsString(sourceId)),
    "joinKey" -> JsString("id"), "joinType" -> JsString("inner"))

  "a real run" should {
    "sync and read the stored rows, again and again, under row-level security" in {
      val name = table(1, 2, 3)
      val id   = source(name)
      storedCount(id) shouldBe 0
      val pipelineId = pipeline(id)
      rowCount(run(pipelineId)) shouldBe 3
      add(name, 4, 5)
      exec(s"DELETE FROM $name WHERE id < 3")
      rowCount(run(pipelineId)) shouldBe 5
      storedCount(id) shouldBe 5
    }

    "sync the second source of an enabled step, once, and of no disabled one" in {
      val (left, right, off) = (table(1, 2), table(1, 2, 3), table(1))
      val (leftId, rightId, offId) = (source(left), source(right), source(off))
      val pipelineId = pipeline(leftId)
      addStep(pipelineId, "join", joinWith(rightId))
      addStep(pipelineId, "join", joinWith(rightId))
      addStep(pipelineId, "join", joinWith(offId), enabled = false)
      rowCount(run(pipelineId)) shouldBe 2
      storedCount(rightId) shouldBe 3
      state(rightId).split('|')(2) shouldBe "1"
      storedCount(offId) shouldBe 0
    }

    "fail with the source's name and the text when the sync is refused, and keep what is stored" in {
      val name       = table(1)
      val id         = source(name)
      val pipelineId = pipeline(id)
      run(pipelineId)
      val before = state(id)
      exec(s"INSERT INTO $name VALUES (NULL)")
      val (code, text) = call(HttpMethods.POST, s"/api/pipelines/$pipelineId/run")
      code shouldBe 422
      text.parseJson.asJsObject.fields("message").convertTo[String] should include(s"""Source "orders": ${SqlSyncMessages.nullValues("id")}""")
      state(id) shouldBe before
    }

    // 1,000 columns with long names and no value: what a sync writes of a row is mostly the names, which the limit is met by
    // at a few MiB of rows.
    "fail with the source's name when the sync is too large, keep what is stored, and run once the row cap is lower" in {
      val name    = table(1, 2)
      val columns = (1 to 999).map(i => "NULL::int AS c" + ("x" * 55) + f"$i%03d").mkString(", ")
      val config  = (cap: Int) => sqlConfig(s"SELECT id, $columns FROM $name", incremental() :+ ("rowCap" -> JsNumber(cap)): _*)
      val (code, created) = createSql(config(1000))
      withClue(created)(code shouldBe 201)
      val id         = idOf(created)
      val pipelineId = pipeline(id)
      rowCount(run(pipelineId)) shouldBe 2
      val before = state(id)
      add(name, 3 to 600: _*)
      val (refused, text) = call(HttpMethods.POST, s"/api/pipelines/$pipelineId/run")
      refused shouldBe 422
      text.parseJson.asJsObject.fields("message").convertTo[String] should
        include(s"""Source "orders": ${SourceReadLimits.sqlBudgetMessage(SourceReadLimits.SqlReadBudgetBytes)}""")
      state(id) shouldBe before

      exec(s"""UPDATE data_sources SET config = jsonb_set(config, '{rowCap}', '50') WHERE id = '$id'""")
      run(pipelineId)
      storedCount(id) should be > 2
    }

    "say that more rows are waiting, in its answer and its record" in {
      val name       = table(1)
      val id         = source(name, rowCap = Some(2))
      val pipelineId = pipeline(id)
      run(pipelineId)
      add(name, 2, 3, 4)
      val result = run(pipelineId)
      result.compactPrint should include("""Source \"orders\" has more new rows than one run reads. The next run reads on from there.""")
      result.compactPrint should include(""""moreRowsWaiting":true""")
      ok(HttpMethods.GET, s"/api/pipelines/$pipelineId/run-history").compactPrint should include(""""moreRowsWaiting":true""")
      run(pipelineId).compactPrint should include(""""moreRowsWaiting":true""")
      // The third run from the start reads the last of them.
      run(pipelineId).compactPrint should not include "moreRowsWaiting"
    }

    "keep the synced rows when a later step fails" in {
      val (name, gone) = (table(1, 2), table(1))
      val id           = source(name)
      val request      = JsObject("name" -> JsString("gone"), "type" -> JsString("sql"), "config" -> sqlConfig(s"SELECT * FROM $gone"))
      val goneId = ok(HttpMethods.POST, "/api/sources", userA, Some(request))
        .asJsObject.fields("source").asJsObject.fields("id").convertTo[String]
      val pipelineId = pipeline(id)
      addStep(pipelineId, "join", joinWith(goneId))
      // The walk reads the second source after the sync, and its table is not there any more.
      exec(s"DROP TABLE $gone")
      call(HttpMethods.POST, s"/api/pipelines/$pipelineId/run")._1 should be >= 400
      storedCount(id) shouldBe 2
    }

    "by an editor of the pipeline add rows to the owner's source, which stays closed to the editor" in {
      val name       = table(1)
      val id         = source(name)
      val pipelineId = pipeline(id)
      await(superDb.run(sqlu"""INSERT INTO resource_permissions (resource_type, resource_id, grantee_id, role, created_at)
                               VALUES ('pipeline', $pipelineId, $userB::uuid, 'editor', now())"""))
      add(name, 2)
      rowCount(run(pipelineId, userB)) shouldBe 2
      storedCount(id) shouldBe 2
      call(HttpMethods.GET, s"/api/sources/$id/preview", userB)._1 shouldBe 404
      call(HttpMethods.GET, s"/api/data-sources/$id/sample", userB)._1 shouldBe 404
      call(HttpMethods.POST, s"/api/sources/$id/refresh", userB)._1 shouldBe 404
    }
  }

  "a refresh" should {
    "sync, and answer the source with its columns" in {
      val name = table(1, 2)
      val id   = source(name)
      val (code, text) = call(HttpMethods.POST, s"/api/sources/$id/refresh")
      withClue(text)(code shouldBe 200)
      text should include(""""name":"id"""")
      storedCount(id) shouldBe 2
      exec(s"ALTER TABLE $name RENAME id TO number")
      val (refused, message) = call(HttpMethods.POST, s"/api/sources/$id/refresh")
      refused shouldBe 422
      message should include(SqlSyncMessages.columnMissing("id").replace("\"", "\\\""))
      storedCount(id) shouldBe 2
    }
  }

  /** Every request that only looks at a source or a pipeline over it. */
  private def lookAt(sourceId: String, pipelineId: String, stepId: String): Unit = {
    ok(HttpMethods.GET, s"/api/pipelines/$pipelineId/steps/$stepId/preview")
    ok(HttpMethods.POST, s"/api/pipelines/$pipelineId/preview")
    ok(HttpMethods.POST, s"/api/pipelines/$pipelineId/run?dry=true")
    ok(HttpMethods.GET, s"/api/data-sources/$sourceId/sample")
    ok(HttpMethods.GET, s"/api/sources/$sourceId/preview")
    ok(HttpMethods.GET, s"/api/pipelines/$pipelineId/analyze")
    ok(HttpMethods.POST, s"/api/pipelines/$pipelineId/outputs", userA, Some(JsObject("kind" -> JsString("table"), "name" -> JsString("t"))))
    val root = await(superDb.run(sql"SELECT id FROM pipeline_roots WHERE pipeline_id = $pipelineId".as[String].head))
    val draft = JsObject(
      "roots" -> JsArray(JsObject("id" -> JsString(root), "rows" -> JsArray(JsObject("id" -> JsNumber(1))))),
      "steps" -> JsArray(JsObject("id" -> JsString("s"), "kind" -> JsString("limit"), "enabled" -> JsBoolean(true), "position" -> JsNumber(0),
        "config" -> JsObject("count" -> JsNumber(1)), "rootId" -> JsString(root))))
    val (code, text) = call(HttpMethods.POST, s"/api/pipelines/$pipelineId/draft-preview", userA, Some(draft))
    withClue(text)(code shouldBe 200)
  }

  "looking at a source that has synced" should {
    "store no row and move nothing, and show the stored rows" in {
      val name       = table(1, 2)
      val id         = source(name)
      val pipelineId = pipeline(id)
      val stepId     = addStep(pipelineId, "limit", JsObject("count" -> JsNumber(100)))
      run(pipelineId)
      add(name, 3)
      exec(s"DELETE FROM $name WHERE id = 1")
      val before = state(id)
      lookAt(id, pipelineId, stepId)
      state(id) shouldBe before
      // The stored rows 1 and 2, not the table's 2 and 3.
      rowCount(ok(HttpMethods.POST, s"/api/pipelines/$pipelineId/run?dry=true").asJsObject) shouldBe 2
      ok(HttpMethods.GET, s"/api/sources/$id/preview").asJsObject.fields("rows") shouldBe
        JsArray(JsObject("id" -> JsNumber(1)), JsObject("id" -> JsNumber(2)))
    }

    "show the newest stored rows in the source's preview" in {
      val name = table((1 to 15): _*)
      val id   = source(name)
      run(pipeline(id))
      val rows = ok(HttpMethods.GET, s"/api/sources/$id/preview").asJsObject.fields("rows").asInstanceOf[JsArray].elements
      rows.map(_.asJsObject.fields("id").convertTo[Int]) shouldBe (6 to 15).toVector
    }
  }

  "looking at a source that has never synced" should {
    "read the database and store nothing" in {
      val name       = table(1, 2)
      val id         = source(name)
      val pipelineId = pipeline(id)
      val stepId     = addStep(pipelineId, "limit", JsObject("count" -> JsNumber(100)))
      lookAt(id, pipelineId, stepId)
      rowCount(ok(HttpMethods.POST, s"/api/pipelines/$pipelineId/run?dry=true").asJsObject) shouldBe 2
      val config = sqlConfig(s"SELECT * FROM $name", "syncMode" -> JsString("incremental"), "cursorColumn" -> JsString("id"))
      val request = Some(JsObject("type" -> JsString("sql"), "config" -> config))
      ok(HttpMethods.POST, "/api/sources/infer", userA, request)
      ok(HttpMethods.POST, "/api/sources/test", userA, request)
      storedCount(id) shouldBe 0
      await(superDb.run(sql"SELECT count(*) FROM source_row_state WHERE data_source_id = $id".as[Int].head)) shouldBe 0
    }
  }

  "the stored rows of an incremental source" should {
    "count for the live rules and the cost estimate" in {
      val id = source(table(1, 2, 3))
      ok(HttpMethods.POST, s"/api/sources/$id/refresh")
      val pipelineId = PipelineId(pipeline(id))
      implicit val ec: ExecutionContext = ExecutionContext.global
      val sources   = new DataSourceRepository(ctx)
      val pipelines = new PipelineRepository(ctx, sources)
      await(new LiveScheduleFacts(pipelines, new PipelineStepRepository(ctx), sources).maxRows(pipelineId, Seq(DataSourceId(id)))) shouldBe Some(3L)
      val cost = await(new PipelineCostInputGathering(pipelines, sources).gather(pipelineId, Vector.empty, None, sources.findByIdInternal))
      cost.roots.map(_.datasetRowCount) shouldBe Vector(Some(3L))
    }
  }
}
