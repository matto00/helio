package com.helio.services.sources

import com.helio.api.protocols.patchsets.{Edit, EditTarget, PatchSet}
import com.helio.api.protocols.pipelines.{CreatePipelineRequest, CreatePipelineRootRequest, CreatePipelineTransactionalOutputRequest, PipelineProposal, PipelineProposalSource}
import com.helio.domain.model.{DataSourceId, DataSourceKind}
import com.helio.services.ServiceError
import com.helio.testsupport.StoredColumns
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import java.util.UUID
import scala.concurrent.Future

/** HEL-2000 D4 residuals, pinned as they are TODAY (this change alters none of them): an inline SQL root whose schema read is refused busy by the rows pool
 *  is NOT a 503 on these routes. Same setup and discriminator as [[SqlDirectClaimRoutesSpec]]: a small pool held full, a 1 s budget, `sqlResolveHost` calls
 *  equal to EXACTLY the stated validation-time count (so a read that was not stopped by its claim, which would connect and add one, turns each case red), the
 *  pool holding only the filler afterwards. A follow-up may change these shapes; it must change these cases with them. */
class SqlDirectClaimResidualsSpec extends AnyWordSpec with Matchers with SqlDirectClaimFixture {

  private def root = PipelineProposalSource(None, Some(DataSourceKind.Sql), Some("Inline"), None, None, Some(sqlPayload()), None)

  private val chart = CreatePipelineTransactionalOutputRequest(
    None, "chart", "Out", Some("""{"chartType":"bar","fieldMapping":{"xAxis":"g","yAxis":"g"}}""".parseJson.asJsObject), None
  )

  private def withFullPool[T](validation: Int)(call: Stack => Future[T]): T = {
    val full = new FullPool
    val s    = stack(full.claim())
    val t0   = System.nanoTime()
    val out  = await(call(s))
    ((System.nanoTime() - t0) / 1e6) should be < 5000.0
    s.resolves.count.get shouldBe validation
    full.pool.inUse shouldBe 64 * KiB
    full.pool.waiting shouldBe 0
    full.release()
    full.pool.inUse shouldBe 0L
    out
  }

  "Proposal validate with a busy inline SQL root" should {
    "answer success with no busy signal when no Output depends on the root (one validation resolve)" in {
      val user = newUser()
      withFullPool(1)(_.proposalService.validate(PipelineProposal("P", Vector(root), Vector.empty), user)) shouldBe Right(())
    }

    "be refused with the existing schema-read 400 naming the busy message when an Output's field mapping depends on the root" in {
      val user = newUser()
      val err  = withFullPool(1)(_.proposalService.validate(PipelineProposal("P", Vector(root), Vector.empty, Vector(chart)), user)).swap.getOrElse(fail("expected a refusal"))
      err shouldBe a[ServiceError.BadRequest]
      err.message should include("could not read the source schema")
      err.message should include(BusyMessage)
    }
  }

  "Proposal apply with a busy inline SQL root" should {
    "answer 201 with a blocked run carrying the busy message (the dry run and createSql each resolve once)" in {
      val user     = newUser()
      val response = withFullPool(2)(_.proposalService.apply(PipelineProposal("P", Vector(root), Vector.empty), user)).getOrElse(fail("expected a created pipeline"))
      response.run.blocked shouldBe true
      response.run.blockedReason.getOrElse("") should include(BusyMessage)
      response.sources should have size 1
    }
  }

  private def sqlRootJson: JsObject = JsObject(
    "type" -> JsString("sql"), "name" -> JsString("Inline"), "clientId" -> JsString("r0"),
    "sqlConfig" -> JsObject(
      "dialect" -> JsString("postgresql"), "host" -> JsString("localhost"), "port" -> JsNumber(pg.getPort), "database" -> JsString("postgres"),
      "user" -> JsString("postgres"), "password" -> JsString("postgres"), "query" -> JsString(Query), "tlsMode" -> JsString("insecure")
    )
  )

  /** A patch-set `pipeline` create edit over the inline SQL root; `mapped` adds an Output whose field mapping names a root column. */
  private def createEdit(mapped: Boolean): PatchSet = {
    val outputs = if (!mapped) JsArray() else JsArray(JsObject(
      "kind" -> JsString("chart"), "name" -> JsString("Out"), "rootClientId" -> JsString("r0"),
      "config" -> JsObject("chartType" -> JsString("bar"), "fieldMapping" -> JsObject("xAxis" -> JsString("g"), "yAxis" -> JsString("g")))
    ))
    val patch = JsObject("name" -> JsString(s"P-${UUID.randomUUID()}"), "roots" -> JsArray(sqlRootJson), "outputs" -> outputs)
    PatchSet(None, Vector(Edit(EditTarget("pipeline", None), "create", None, None, None, None, None, Some(patch))))
  }

  "Patch-set preview with a busy inline SQL root" should {
    "resolve without a busy signal when no Output depends on the root (one validation resolve)" in {
      val user = newUser()
      withFullPool(1)(_.previewService.preview(createEdit(mapped = false), user)).isRight shouldBe true
    }

    "be refused with the schema-read error naming the busy message when an Output's field mapping depends on the root" in {
      val user = newUser()
      val err  = withFullPool(1)(_.previewService.preview(createEdit(mapped = true), user)).swap.getOrElse(fail("expected a refusal"))
      err.message should include(BusyMessage)
    }
  }

  "POST /api/pipelines with a busy inline SQL root" should {
    "save the pipeline and the source with an empty schema and carry no busy message (one create-time resolve)" in {
      val user    = newUser()
      val request = CreatePipelineRequest("P", Vector(CreatePipelineRootRequest(`type` = Some(DataSourceKind.Sql), name = Some("Inline"), sqlConfig = Some(sqlPayload()))))
      val summary = withFullPool(1)(_.pipelineService.create(request, user)).getOrElse(fail("expected a created pipeline"))
      summary.toString should not include BusyMessage
      val source = await(dataSourceRepo.findByIdOwned(DataSourceId(summary.roots.head.dataSourceId), user)).getOrElse(fail("the source was not saved"))
      await(StoredColumns.of(dataSourceRepo, source.id)) shouldBe empty
    }
  }
}
