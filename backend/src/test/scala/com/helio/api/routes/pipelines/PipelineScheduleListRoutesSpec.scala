package com.helio.api.routes.pipelines

import com.helio.testsupport.{JsonSchemaValidation, SharedPipelineSeeds => Seeds, TwoUserRlsApiFixture}
import org.apache.pekko.http.scaladsl.model.{HttpMethods, StatusCodes}
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.sql.Timestamp
import java.time.Instant
import java.util.UUID

/** HEL-1574: `GET /api/pipeline-schedules` -- the caller's enabled schedules plus the sources feeding them. */
class PipelineScheduleListRoutesSpec extends TwoUserRlsApiFixture {

  private def get(user: String): JsObject =
    req(HttpMethods.GET, "/api/pipeline-schedules", user) ~> routes ~> check {
      status shouldBe StatusCodes.OK
      responseAs[String].parseJson.asJsObject
    }

  private def seedSource(owner: String, name: String): String = {
    val id = UUID.randomUUID().toString
    await(privilegedDb.run(
      sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at)
             VALUES ($id::uuid, $name, 'csv', '{"path":"x.csv"}'::jsonb, $owner::uuid, now(), now())"""
    ))
    id
  }

  private def seedPipeline(owner: String, name: String, sources: Seq[String], nextRun: Option[String], enabled: Boolean = true): String = {
    val id = UUID.randomUUID().toString
    await(privilegedDb.run(DBIO.seq(
      sqlu"INSERT INTO pipelines (id, name, owner_id, created_at, updated_at) VALUES ($id, $name, $owner::uuid, now(), now())",
      DBIO.seq(sources.zipWithIndex.map { case (s, i) =>
        val rootId = UUID.randomUUID().toString
        sqlu"INSERT INTO pipeline_roots (id, pipeline_id, data_source_id, position) VALUES ($rootId, $id, $s::uuid, $i)"
      }: _*),
      sqlu"""INSERT INTO pipeline_schedules (id, pipeline_id, kind, expression, enabled, timezone, next_run_at)
             VALUES (${UUID.randomUUID().toString}, $id, 'interval', '3600', $enabled, 'UTC', ${nextRun.map(Instant.parse).map(Timestamp.from)})"""
    )))
    id
  }

  private def reset(): Unit =
    await(privilegedDb.run(sqlu"TRUNCATE pipelines, data_sources, resource_permissions CASCADE"))

  private def getShared(user: String, query: String = "?include=shared"): JsObject =
    req(HttpMethods.GET, s"/api/pipeline-schedules$query", user) ~> routes ~> check {
      status shouldBe StatusCodes.OK
      responseAs[String].parseJson.asJsObject
    }

  private def itemsOf(r: JsObject): Vector[JsObject] = r.fields("items").convertTo[Vector[JsObject]]
  private def namesOf(r: JsObject): Vector[String]   = itemsOf(r).map(_.fields("pipelineName").convertTo[String])

  "GET /api/pipeline-schedules?include=shared (HEL-2096)" should {

    "give a viewer and an editor grantee the shared schedule with accessRole, and never the owner's sources" in {
      reset()
      val viewerP = Seeds.pipeline(privilegedDb, userA, "A to B viewer")
      val editorP = Seeds.pipeline(privilegedDb, userA, "A to B editor")
      Seeds.schedule(privilegedDb, viewerP, Some("2030-01-01T09:00:00Z"))
      Seeds.schedule(privilegedDb, editorP, Some("2030-01-01T10:00:00Z"))
      Seeds.grant(privilegedDb, viewerP, Some(userB), "viewer")
      Seeds.grant(privilegedDb, editorP, Some(userB), "editor")
      val r = getShared(userB)
      itemsOf(r).map(i => i.fields("pipelineName").convertTo[String] -> i.fields("accessRole").convertTo[String]) shouldBe
        Vector("A to B viewer" -> "viewer", "A to B editor" -> "editor")
      itemsOf(r).head.fields("pipelineId") shouldBe JsString(viewerP)
      r.fields("sources") shouldBe JsArray()
    }

    "mark the caller's own items owner and merge owned and shared items by nextRunAt" in {
      reset()
      val own1    = Seeds.pipeline(privilegedDb, userB, "own late")
      val own2    = Seeds.pipeline(privilegedDb, userB, "own early")
      val shared1 = Seeds.pipeline(privilegedDb, userA, "shared middle")
      val shared2 = Seeds.pipeline(privilegedDb, userA, "shared none")
      Seeds.schedule(privilegedDb, own1, Some("2030-01-01T12:00:00Z"))
      Seeds.schedule(privilegedDb, own2, Some("2030-01-01T08:00:00Z"))
      Seeds.schedule(privilegedDb, shared1, Some("2030-01-01T10:00:00Z"))
      Seeds.schedule(privilegedDb, shared2, None)
      Seeds.grant(privilegedDb, shared1, Some(userB), "viewer")
      Seeds.grant(privilegedDb, shared2, Some(userB), "editor")
      val items = itemsOf(getShared(userB))
      items.map(_.fields("pipelineName").convertTo[String]) shouldBe Vector("own early", "shared middle", "own late", "shared none")
      items.map(_.fields("accessRole").convertTo[String]) shouldBe Vector("owner", "viewer", "owner", "editor")
    }

    "skip a shared pipeline whose schedule is disabled" in {
      reset()
      val p = Seeds.pipeline(privilegedDb, userA, "A disabled")
      Seeds.schedule(privilegedDb, p, Some("2030-01-01T09:00:00Z"), enabled = false)
      Seeds.grant(privilegedDb, p, Some(userB), "viewer")
      namesOf(getShared(userB)) shouldBe empty
    }

    "leave the default mode unchanged: no shared item and no accessRole" in {
      reset()
      val shared = Seeds.pipeline(privilegedDb, userA, "A shared")
      val own    = Seeds.pipeline(privilegedDb, userB, "B own")
      Seeds.schedule(privilegedDb, shared, Some("2030-01-01T09:00:00Z"))
      Seeds.schedule(privilegedDb, own, Some("2030-01-01T10:00:00Z"))
      Seeds.grant(privilegedDb, shared, Some(userB), "viewer")
      val r = getShared(userB, "")
      namesOf(r) shouldBe Vector("B own")
      itemsOf(r).foreach(_.fields should not contain key("accessRole"))
    }

    "show a stranger nothing of another user's schedule" in {
      reset()
      val p = Seeds.pipeline(privilegedDb, userA, "A only")
      Seeds.schedule(privilegedDb, p, Some("2030-01-01T09:00:00Z"))
      Seeds.grant(privilegedDb, p, Some(userC), "viewer")
      namesOf(getShared(userB)) shouldBe empty
      namesOf(getShared(userC)) shouldBe Vector("A only")
    }

    "answer 400 for an include value other than shared" in {
      req(HttpMethods.GET, "/api/pipeline-schedules?include=all", userB) ~> routes ~> check {
        status shouldBe StatusCodes.BadRequest
      }
    }
  }

  "GET /api/pipeline-schedules" should {

    "return 200 with empty items and sources when the caller has no schedules" in {
      reset()
      val r = get(userA)
      r.fields("items") shouldBe JsArray()
      r.fields("sources") shouldBe JsArray()
    }

    "list only the caller's enabled schedules, soonest first, nulls last" in {
      reset()
      val s = seedSource(userA, "src")
      seedPipeline(userA, "Late", Seq(s), Some("2030-01-01T14:00:00Z"))
      seedPipeline(userA, "Early", Seq(s), Some("2030-01-01T09:00:00Z"))
      seedPipeline(userA, "Unscheduled-time", Seq(s), None)
      seedPipeline(userA, "Disabled", Seq(s), Some("2030-01-01T01:00:00Z"), enabled = false)
      seedPipeline(userB, "Not mine", Seq(seedSource(userB, "bsrc")), Some("2030-01-01T00:30:00Z"))
      val names = get(userA).fields("items").convertTo[Vector[JsObject]].map(_.fields("pipelineName").convertTo[String])
      names shouldBe Vector("Early", "Late", "Unscheduled-time")
      get(userB).fields("items").convertTo[Vector[JsObject]].map(_.fields("pipelineName").convertTo[String]) shouldBe Vector("Not mine")
    }

    "show a source feeding several pipelines once, with the soonest run and that pipeline" in {
      reset()
      val s = seedSource(userA, "shared")
      seedPipeline(userA, "A", Seq(s), Some("2030-01-01T14:00:00Z"))
      val b = seedPipeline(userA, "B", Seq(s), Some("2030-01-01T09:00:00Z"))
      val sources = get(userA).fields("sources").convertTo[Vector[JsObject]]
      sources should have size 1
      sources.head.fields("sourceId") shouldBe JsString(s)
      sources.head.fields("pipelineId") shouldBe JsString(b)
      sources.head.fields("pipelineName") shouldBe JsString("B")
      sources.head.fields("nextRunAt").convertTo[String] should startWith("2030-01-01T09:00")
    }

    "omit a source that feeds only disabled schedules" in {
      reset()
      val s = seedSource(userA, "only-disabled")
      seedPipeline(userA, "Off", Seq(s), Some("2030-01-01T09:00:00Z"), enabled = false)
      get(userA).fields("sources") shouldBe JsArray()
    }

    "give a source whose only enabled pipeline has no next run no nextRunAt key, and a body that validates against the schema (HEL-2115)" in {
      reset()
      val s = seedSource(userA, "no-next-run")
      seedPipeline(userA, "No next run", Seq(s), None)
      val raw = req(HttpMethods.GET, "/api/pipeline-schedules", userA) ~> routes ~> check {
        status shouldBe StatusCodes.OK
        responseAs[String]
      }
      val sources = raw.parseJson.asJsObject.fields("sources").convertTo[Vector[JsObject]]
      sources should have size 1
      sources.head.fields("sourceId") shouldBe JsString(s)
      sources.head.fields.contains("nextRunAt") shouldBe false
      val schema = JsonSchemaValidation.compile("pipelines/pipeline-schedule-list-response.schema.json")
      withClue(s"body: $raw; ") {
        JsonSchemaValidation.validationErrors(schema, raw) shouldBe empty
      }
    }

    "list every scheduled pipeline and source for a caller with many (two queries by construction, no per-row lookups)" in {
      reset()
      val sources = (1 to 5).map(i => seedSource(userA, s"s$i"))
      sources.foreach(s => seedPipeline(userA, s"p-$s", Seq(s), Some("2030-01-01T09:00:00Z")))
      val r = get(userA)
      r.fields("items").convertTo[Vector[JsValue]] should have size 5
      r.fields("sources").convertTo[Vector[JsValue]] should have size 5
    }
  }
}
