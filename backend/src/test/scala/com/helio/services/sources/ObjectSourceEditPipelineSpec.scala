package com.helio.services.sources

import com.helio.api.protocols.pipelines.{CreatePipelineRequest, CreatePipelineRootRequest, CreatePipelineStepRequest}
import com.helio.api.protocols.sources.PatchDataSourceRequest
import com.helio.domain.connectors.{FakeObject, MultiObjectHarness}
import com.helio.domain.model._
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.pipelines.{OutputRepository, PipelineRepository, PipelineRootRepository, PipelineStepRepository}
import com.helio.services.pipelines.PipelineService
import org.scalatest.BeforeAndAfterAll
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

/** HEL-2316: what a pipeline says after an edit drops a column one of its steps uses. */
trait ObjectSourceEditPipelineBehaviours extends BeforeAndAfterAll { this: AnyWordSpec with ObjectSourceServiceFixture with MultiObjectHarness =>

  override def beforeAll(): Unit = { super.beforeAll(); startFixture() }
  override def afterAll(): Unit = { stopFixture(); super.afterAll() }

  private def serveBoth(): Unit =
    serve(Seq(FakeObject("with.csv", "id,amount\n1,5\n"), FakeObject("without.csv", "id,total\n1,5\n")), 1000, _ => None, None)

  "a step that uses a vanished column" should {
    "stay in the pipeline and be named by analyze, while a run reads the new file without it" in {
      val ctx      = new DbContext(db, db)
      val steps    = new PipelineStepRepository(ctx)
      val pipeline = new PipelineService(
        new PipelineRepository(ctx, sources), steps, sources, outputRepo = new OutputRepository(ctx), pipelineRootRepo = new PipelineRootRepository(ctx))

      serveBoth()
      val id  = created("vanishing", "with.csv", None)
      val req = CreatePipelineRequest(name = "p", roots = Vector(CreatePipelineRootRequest(sourceId = Some(id.value))))
      val pid = PipelineId(await(pipeline.create(req, user)).fold(e => fail(e.message), identity).id)
      val select = CreatePipelineStepRequest(`type` = "select", config = JsObject("fields" -> JsArray(JsString("id"), JsString("amount"))))
      await(pipeline.addStep(pid, select, user)) shouldBe a[Right[_, _]]

      serveBoth()
      await(service.configEdit.patch(id, PatchDataSourceRequest(None, Some(JsObject("objectKey" -> JsString("without.csv")))), user, unit()))
        .fold(e => fail(e.message), _.fetchError shouldBe None)

      val persisted = await(steps.listByPipeline(pid, user))
      persisted should have size 1
      val analyzed = await(pipeline.analyze(pid, user, unit())).fold(e => fail(e.message), identity)
      analyzed.warnings.map(w => w.code -> w.message) shouldBe Vector(
        "field-not-in-input-schema" -> "select: field 'amount' not found in this step's inferred input schema (available: id, total)")

      // What a run does today: it reads the new file and succeeds without the column, saying nothing. Analyze is what names it.
      val source = await(sources.findByIdInternal(id)).get
      val rows   = await(engine.loadRowsWithStats(source, sources))._1
      await(engine.execute(rows, persisted, sources)).map(_.keySet) shouldBe Seq(Set("id"))
    }
  }
}

class S3ObjectSourceEditPipelineSpec extends AnyWordSpec with S3ObjectSourceFixture with ObjectSourceEditPipelineBehaviours

class GcsObjectSourceEditPipelineSpec extends AnyWordSpec with GcsObjectSourceFixture with ObjectSourceEditPipelineBehaviours
