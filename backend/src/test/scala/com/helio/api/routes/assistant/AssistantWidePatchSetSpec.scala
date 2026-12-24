package com.helio.api.routes.assistant

import com.helio.domain.connectors.SchemaUnits
import com.helio.testsupport.RecordingRowsPool
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.apache.pekko.http.scaladsl.testkit.RouteTestTimeout
import org.scalatest.concurrent.Eventually
import org.scalatest.time.{Millis, Seconds, Span}
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.util.UUID
import scala.concurrent.duration._

/** HEL-2239: the assistant's patch-set apply runs a read-only stale check and then the apply on ONE schema unit. What the check held is gone when it ends,
 *  so a set that edits a wide source and reads it applies exactly as through `POST /api/patch-sets/apply`, and the pool is left empty. */
class AssistantWidePatchSetSpec extends AssistantProposalOutcomeSpecBase with AssistantPatchOutcomeHelpers with Eventually {

  /** A 25,000-column list kept with its JSON copy, plus that list read once more, does not fit this pool; the apply needs only the first. */
  private val pool = new RecordingRowsPool(16L * 1024L * 1024L)

  override protected def schemaUnits: SchemaUnits = pool.units()

  override implicit val patienceConfig: PatienceConfig = PatienceConfig(Span(30, Seconds), Span(100, Millis))

  private implicit val routeTimeout: RouteTestTimeout = RouteTestTimeout(60.seconds)

  private var source   = ""
  private var pipeline = ""
  private var step     = ""

  override def beforeAll(): Unit = {
    super.beforeAll()
    source = UUID.randomUUID().toString
    await(ctx.withSystemContext(
      sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at, inferred_schema)
             VALUES ($source, 'assistant-wide', 'csv', '{"path":"w.csv"}'::jsonb, $userId::uuid, now(), now(),
                     (SELECT jsonb_agg(jsonb_build_object('name', 'sleeper_f' || lpad(i::text, 7, '0'), 'type', 'integer') ORDER BY i)
                        FROM generate_series(1, 25000) AS g(i)))"""
    ))
    authed(Post("/api/pipelines", json(s"""{"name":"assistant-wide-pipe","roots":[{"sourceId":"$source"}]}"""))) ~> routes ~> check {
      status shouldBe StatusCodes.Created
      pipeline = idOf(responseAs[String])
    }
    authed(Post(s"/api/pipelines/$pipeline/steps", json("""{"type":"limit","config":{"count":10}}"""))) ~> routes ~> check {
      status shouldBe StatusCodes.Created
      step = idOf(responseAs[String])
    }
  }

  private def rename(to: String): String = s"""{"target":{"kind":"dataSource","id":"$source"},"op":"update","patch":{"name":"$to"}}"""

  private def output(name: String): String =
    s"""{"target":{"kind":"output","parentId":"$pipeline"},"op":"create","patch":{"name":"$name","kind":"table","nodeStepId":"$step"}}"""

  private def create(name: String): String =
    s"""{"target":{"kind":"pipeline"},"op":"create","patch":{"name":"$name","roots":[{"sourceId":"$source","clientId":"r0"}],
        "steps":[{"clientId":"s1","type":"limit","config":{"count":5},"rootClientId":"r0"}],"outputs":[{"nodeClientId":"s1","name":"o","kind":"table"}]}}"""

  private def applies(toolUseId: String, edits: String*): Unit = {
    val outcome = applyPatchOutcome(newConversation(), toolUseId, patchSet(edits: _*))
    withClue(outcome.compactPrint.take(600))(outcome.fields("status") shouldBe JsString("applied"))
    eventually(pool.inUse shouldBe 0L)
    ()
  }

  "an assistant patch-set apply over a wide source" should {
    "apply a rename and then an Output over it" in applies("tu_rename_output", rename("wide-a"), output("out-a"))

    "apply an Output over it and then a rename" in applies("tu_output_rename", output("out-b"), rename("wide-b"))

    "apply a rename and then a pipeline create over it" in applies("tu_rename_create", rename("wide-c"), create("made-c"))

    "apply a pipeline create over it and then a rename" in applies("tu_create_rename", create("made-d"), rename("wide-d"))
  }
}
