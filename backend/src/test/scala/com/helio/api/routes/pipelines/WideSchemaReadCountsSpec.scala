package com.helio.api.routes.pipelines

import com.helio.domain.{JoinConfig, RenameConfig}
import com.helio.domain.connectors.RestApiConnectorDriver
import com.helio.domain.model.{AuthenticatedUser, PipelineId, PipelineRootId, UserId, WorkspaceResourceType}
import com.helio.domain.steps.SecondaryInput
import com.helio.infrastructure.persistence.auth.ConnectorCredentialRepository
import com.helio.infrastructure.persistence.pipelines.PipelineStepRepository
import com.helio.infrastructure.persistence.sources.ConnectorRepository
import com.helio.infrastructure.persistence.sources.DataSourceRepository.SchemaParseCounters
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.HttpRequest
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.{AtomicInteger, AtomicLong}
import scala.concurrent.Future

/** HEL-2239 task 1.2 (design D8, D9): how many WHOLE stored column lists each route family parses (`SchemaParseCounters.fullParseHook`, the column mapper).
 *  The target is 0 on every family (on main 39 of them parsed the list 1 to 6 times). Each example seeds its own source whose column names carry a marker of their own, so a count is that example's alone (a parse
 *  left over from an earlier example's background work is not counted). The list is 40 columns wide: the count does not depend on the width. */
class WideSchemaReadCountsSpec extends PipelineApplyProposalSpecBase with WideSchemaReadFixture {

  override protected val userId = "00000000-0000-0000-0000-00000000239a"

  private implicit val countsSystem: ActorSystem[Nothing] = system.toTyped

  override protected def restDriver(connectorRepo: ConnectorRepository, credentialRepo: ConnectorCredentialRepository): RestApiConnectorDriver =
    new RestApiConnectorDriver(Some(_ => Future.successful(Right(JsArray(JsObject("cnt_a" -> JsString("x"), "cnt_b" -> JsNumber(1)))))))

  private val parses  = new ConcurrentHashMap[String, AtomicLong]()
  private val Marker  = "wmk\\d+x".r

  override def beforeAll(): Unit = {
    super.beforeAll()
    SchemaParseCounters.fullParseHook = text => Marker.findFirstIn(text.take(200)).foreach(m => parses.computeIfAbsent(m, _ => new AtomicLong()).incrementAndGet())
  }

  override def afterAll(): Unit = {
    SchemaParseCounters.fullParseHook = _ => ()
    super.afterAll()
  }

  private def parsesOf(marker: String): Long = Option(parses.get(marker)).map(_.get).getOrElse(0L)

  private def family(name: String)(body: => Unit): Unit = name in body

  /** Runs `request`, requires a success status (a refused request would read nothing and pass), and returns the body. */
  private def ok(request: HttpRequest): String =
    request ~> routes ~> check {
      val text = responseAs[String]
      withClue(s"status ${status.intValue}: ${text.take(300)} ") { status.isSuccess() shouldBe true }
      text
    }

  private def expectNone(wide: Wide, request: => HttpRequest): Unit = {
    ok(request)
    assertNone(wide)
  }

  private def assertNone(wide: Wide): Unit = {
    val seen = parsesOf(wide.marker)
    withClue(s"observed whole parses of ${wide.marker}: $seen (target 0) ") { seen shouldBe 0L }
  }

  private def authed(r: HttpRequest) = r.addHeader(sessionCookie).addHeader(csrfHeader)
  private def get(path: String)                = authed(Get(path))
  private def post(path: String, body: String) = authed(Post(path, json(body)))
  private def put(path: String, body: String)  = authed(Put(path, json(body)))
  private def patch(path: String, body: String) = authed(Patch(path, json(body)))
  private def delete(path: String)             = authed(Delete(path))

  private lazy val stepRepo = new PipelineStepRepository(systemDb)(system.dispatcher)

  /** A pipeline over `wide` with one rename step; returns (pipelineId, stepId). Seeded without a route, so nothing is parsed here. */
  private def pipelineOver(wide: Wide): (String, String) = {
    val (id, root) = seedPipelineRow(userId, s"p-${wide.marker}", wide.id)
    val step = await(stepRepo.insertInternal(
      PipelineId(id), "rename", RenameConfig(Map(s"${wide.marker}_1" -> "renamed_one")), enabled = true,
      parentStepId = None, explicitRootId = Some(PipelineRootId(root)), actingUserId = userId
    )).id.value
    (id, step)
  }

  private def rowsOf(wide: Wide): Vector[JsObject] =
    ok(get(s"/api/data-sources/${wide.id}/rows")).parseJson.asJsObject.fields("rows").convertTo[Vector[JsObject]]

  private def edit(body: String) = s"""{"edits":[$body]}"""
  private def renameEdit(wide: Wide) = s"""{"target":{"kind":"dataSource","id":"${wide.id}"},"op":"update","patch":{"name":"renamed-${wide.marker}"}}"""

  "the sources routes" should {
    family("GET /api/data-sources (list)") {
      val w = wideDataset()
      expectNone(w, get("/api/data-sources?limit=200"))
    }
    family("PATCH /api/data-sources/:id (rename)") {
      val w = wideDataset()
      expectNone(w, patch(s"/api/data-sources/${w.id}", """{"name":"renamed"}"""))
    }
    family("DELETE /api/data-sources/:id") {
      val w = wideDataset()
      expectNone(w, delete(s"/api/data-sources/${w.id}"))
    }
    family("GET /api/data-sources/:id/schema") {
      val w = wideDataset()
      expectNone(w, get(s"/api/data-sources/${w.id}/schema"))
    }
    family("PATCH /api/data-sources/:id/schema") {
      val w = wideDataset()
      expectNone(w, patch(s"/api/data-sources/${w.id}/schema", s"""{"fields":[{"name":"${w.marker}_col","type":"string"},{"name":"extra","type":"string"}]}"""))
    }
    family("GET /api/data-sources/:id/rows") {
      val w = wideDataset()
      expectNone(w, get(s"/api/data-sources/${w.id}/rows"))
    }
    family("POST /api/data-sources/:id/rows (append)") {
      val w = wideDataset()
      expectNone(w, post(s"/api/data-sources/${w.id}/rows", """{"rows":[["c"]]}"""))
    }
    family("PUT /api/data-sources/:id/rows (replace)") {
      val w = wideDataset()
      expectNone(w, put(s"/api/data-sources/${w.id}/rows", """{"rows":[["z"]]}"""))
    }
    family("PATCH /api/data-sources/:id/rows/:rowId") {
      val w   = wideDataset()
      val row = rowsOf(w).head.fields
      // the row listing above is itself a family; only the patch is counted here
      parses.remove(w.marker)
      expectNone(w, patch(s"/api/data-sources/${w.id}/rows/${row("id").convertTo[String]}", s"""{"updatedAt":${row("updatedAt").compactPrint},"data":["patched"]}"""))
    }
    family("DELETE /api/data-sources/:id/rows/:rowId") {
      val w   = wideDataset()
      val row = rowsOf(w).head.fields
      parses.remove(w.marker)
      expectNone(w, delete(s"/api/data-sources/${w.id}/rows/${row("id").convertTo[String]}?updatedAt=${row("updatedAt").convertTo[String]}"))
    }
    family("GET /api/data-sources/:id/rows/aggregate") {
      val w = wideDataset(columnType = "integer", cell = "1")
      expectNone(w, get(s"/api/data-sources/${w.id}/rows/aggregate?field=${w.marker}_col&op=sum"))
    }
    family("POST /api/data-sources/:id/refresh (dataset)") {
      val w = wideDataset()
      expectNone(w, post(s"/api/data-sources/${w.id}/refresh", s"""{"columns":[{"name":"${w.marker}_col","type":"string"}],"rows":[["r"]]}"""))
    }
    family("GET /api/data-sources/:id/preview") {
      val w = wideDataset()
      expectNone(w, get(s"/api/data-sources/${w.id}/preview"))
    }
    family("GET /api/data-sources/:id/sample (owner)") {
      val w = wideDataset()
      expectNone(w, get(s"/api/data-sources/${w.id}/sample"))
    }
    family("GET /api/data-sources/:id/sample?pipelineId (pipeline-scoped)") {
      val w = wideDataset()
      val (p, _) = pipelineOver(w)
      expectNone(w, get(s"/api/data-sources/${w.id}/sample?pipelineId=$p"))
    }
    family("GET /api/data-sources/references") {
      val w = wideDataset()
      expectNone(w, get("/api/data-sources/references"))
    }
    family("POST /api/sources/:id/refresh (rest)") {
      val w = wideRest()
      expectNone(w, post(s"/api/sources/${w.id}/refresh", "{}"))
    }
    family("GET /api/sources/:id/preview (rest)") {
      val w = wideRest()
      expectNone(w, get(s"/api/sources/${w.id}/preview"))
    }
    family("PATCH /api/data-sources/:id (config edit)") {
      val w = wideRest()
      expectNone(w, patch(s"/api/data-sources/${w.id}", """{"config":{"endpoint":"/ok?v=2"}}"""))
    }
  }

  "the pipeline routes" should {
    family("POST /api/pipelines with a join over a wide secondary source") {
      val root = wideDataset()
      val w    = wideDataset()
      expectNone(w, post("/api/pipelines",
        s"""{"name":"join create","roots":[{"sourceId":"${root.id}"}],"steps":[{"clientId":"s1","type":"join","config":{"secondaryInput":{"kind":"source","dataSourceId":"${w.id}"},"joinKey":"${root.marker}_1","joinType":"inner"}}]}"""))
    }
    family("POST /api/pipelines/:id/roots") {
      val root = wideDataset()
      val w    = wideDataset()
      val (p, _) = pipelineOver(root)
      expectNone(w, post(s"/api/pipelines/$p/roots", s"""{"sourceId":"${w.id}"}"""))
    }
    family("POST /api/pipelines/:id/draft/save (adding a wide source as a root)") {
      val root = wideDataset()
      val w    = wideDataset()
      val (p, r) = seedPipelineRow(userId, s"draft-${w.marker}", root.id)
      val fingerprint = ok(get(s"/api/pipelines/$p?definition=true")).parseJson.asJsObject.fields("fingerprint").convertTo[String]
      expectNone(w, post(s"/api/pipelines/$p/draft/save",
        s"""{"baseFingerprint":"$fingerprint","steps":[],"outputs":[],"roots":[{"id":"$r"},{"clientId":"n","sourceId":"${w.id}"}]}"""))
    }
    family("GET /api/pipelines (summaries)") {
      val w = wideDataset()
      pipelineOver(w)
      expectNone(w, get("/api/pipelines"))
    }
    family("GET /api/pipelines/:id/analyze") {
      val w = wideDataset()
      val (p, _) = pipelineOver(w)
      expectNone(w, get(s"/api/pipelines/$p/analyze"))
    }
    family("GET /api/pipelines/:id/analyze?concise=true") {
      val w = wideDataset()
      val (p, _) = pipelineOver(w)
      expectNone(w, get(s"/api/pipelines/$p/analyze?concise=true"))
    }
    family("GET /api/pipelines/context-analyze") {
      val w = wideDataset()
      pipelineOver(w)
      expectNone(w, get("/api/pipelines/context-analyze"))
    }
    family("GET /api/pipelines/context-details") {
      val w = wideDataset()
      pipelineOver(w)
      expectNone(w, get("/api/pipelines/context-details"))
    }
    family("GET /api/pipelines/:id/capabilities") {
      val w = wideDataset()
      val (p, s) = pipelineOver(w)
      expectNone(w, get(s"/api/pipelines/$p/capabilities?stepId=$s"))
    }
    family("POST /api/pipelines/:id/validate-expression") {
      val w = wideDataset()
      val (p, s) = pipelineOver(w)
      expectNone(w, post(s"/api/pipelines/$p/validate-expression?stepId=$s", """{"expression":"1 + 1"}"""))
    }
    family("POST /api/pipelines/analyze-proposal") {
      val w = wideDataset()
      expectNone(w, post("/api/pipelines/analyze-proposal", s"""{"pipelineName":"ap","roots":[{"sourceId":"${w.id}"}],"steps":[]}"""))
    }
    family("POST /api/pipelines/:id/run") {
      val w = wideDataset()
      val (p, _) = pipelineOver(w)
      expectNone(w, post(s"/api/pipelines/$p/run", "{}"))
    }
    family("POST /api/pipelines/:id/run with a join over a wide secondary source") {
      val root = wideDataset()
      val w    = wideDataset()
      val (p, r) = seedPipelineRow(userId, s"run-join-${w.marker}", root.id)
      await(stepRepo.insertInternal(
        PipelineId(p), "join", JoinConfig(SecondaryInput.Source(w.id), s"${root.marker}_col", "inner"), enabled = true,
        parentStepId = None, explicitRootId = Some(PipelineRootId(r)), actingUserId = userId
      ))
      expectNone(w, post(s"/api/pipelines/$p/run", "{}"))
    }
    family("GET /api/pipelines/:id/steps/:stepId/preview") {
      val w = wideDataset()
      val (p, s) = pipelineOver(w)
      expectNone(w, get(s"/api/pipelines/$p/steps/$s/preview"))
    }
    family("POST /api/pipelines/:id/steps (a join step naming a wide source)") {
      val root = wideDataset()
      val w    = wideDataset()
      val (p, _) = pipelineOver(root)
      expectNone(w, post(s"/api/pipelines/$p/steps",
        s"""{"type":"join","config":{"secondaryInput":{"kind":"source","dataSourceId":"${w.id}"},"joinKey":"renamed_one","joinType":"inner"}}"""))
    }
  }

  "the workspace and assistant reads" should {
    family("GET /api/workspace/context") {
      val w = wideDataset()
      pipelineOver(w)
      expectNone(w, get("/api/workspace/context"))
    }
    family("the assistant's data-source detail and search (service)") {
      val w = wideDataset()
      val services = workspaceServices()
      val user = AuthenticatedUser(UserId(userId))
      await(services.search.getResource(user, w.id, WorkspaceResourceType.DataSource)).isRight shouldBe true
      await(services.search.find(user, w.name)) should not be empty
      assertNone(w)
    }
    family("the assistant's pipeline detail (service)") {
      val w = wideDataset()
      val (p, _) = pipelineOver(w)
      val services = workspaceServices()
      await(services.search.getResource(AuthenticatedUser(UserId(userId)), p, WorkspaceResourceType.Pipeline)).isRight shouldBe true
      assertNone(w)
    }
  }

  "patch sets" should {
    family("POST /api/patch-sets/preview (rename a data source)") {
      val w = wideDataset()
      expectNone(w, post("/api/patch-sets/preview", edit(renameEdit(w))))
    }
    family("POST /api/patch-sets/apply (rename a data source)") {
      val w = wideDataset()
      expectNone(w, post("/api/patch-sets/apply", edit(renameEdit(w))))
    }
    family("POST /api/patch-sets/:applicationId/undo (rename a data source)") {
      val w       = wideDataset()
      val applied = ok(post("/api/patch-sets/apply", edit(renameEdit(w)))).parseJson.asJsObject
      parses.remove(w.marker)
      expectNone(w, post(s"/api/patch-sets/${applied.fields("applicationId").convertTo[String]}/undo", "{}"))
    }
    family("POST /api/patch-sets/preview (delete a data source)") {
      val w = wideDataset()
      expectNone(w, post("/api/patch-sets/preview", edit(s"""{"target":{"kind":"dataSource","id":"${w.id}"},"op":"delete"}""")))
    }
    family("POST /api/patch-sets/preview (create an Output at a step)") {
      val w = wideDataset()
      val (p, s) = pipelineOver(w)
      expectNone(w, post("/api/patch-sets/preview", edit(s"""{"target":{"kind":"output","parentId":"$p"},"op":"create","patch":{"nodeStepId":"$s","kind":"table","name":"Out"}}""")))
    }
  }

  "panels and teardown" should {
    family("POST /api/panels (a form panel bound to a wide dataset) and POST /api/panels/:id/submit") {
      val w         = wideDataset()
      val dashboard = ok(post("/api/dashboards", s"""{"name":"d-${UUID.randomUUID()}"}""")).parseJson.asJsObject.fields("id").convertTo[String]
      val panel = ok(post("/api/panels",
        s"""{"dashboardId":"$dashboard","title":"f","type":"form","config":{"dataSourceId":"${w.id}","fields":[{"sourceField":"${w.marker}_col","control":"text"}],"submit":{"writeMode":"append"}}}""")
      ).parseJson.asJsObject.fields("id").convertTo[String]
      expectNone(w, post(s"/api/panels/$panel/submit", s"""{"values":{"${w.marker}_col":"v"}}"""))
    }
    family("POST /api/workspace/teardown (dry run over a tagged wide source)") {
      val w = wideDataset()
      tag(w, s"tag-${w.marker}")
      expectNone(w, post("/api/workspace/teardown", s"""{"tag":"tag-${w.marker}","dryRun":true}"""))
    }
  }
}
