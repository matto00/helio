package com.helio.services.sources

import com.helio.api.protocols.sources.{CreateSourceResponse, PatchDataSourceRequest}
import com.helio.domain.connectors.{ConnectorResolveContext, PagingEarlyStop, RestApiConnectorDriver}
import com.helio.domain.engine.SchemaField
import com.helio.domain.model._
import com.helio.testsupport.{PagingRunHarness, StoredColumns}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import java.net.InetAddress
import java.time.Instant
import scala.concurrent.{ExecutionContext, Future}
import scala.util.Try

/** HEL-1907: what a config patch does AFTER it is saved -- re-inference on a data-shaping change (and only then), the kept schema on a failed
 *  fetch, type re-detection, the paging-warning clear, and the next run reading the new row cap. */
class SourceConfigEditReinferSpec extends AnyWordSpec with Matchers with PagingRunHarness {

  extraBodies.put("/rows10", _ => objs(1 to 10))
  extraBodies.put("/named", _ => """[{"id":1,"name":"a"}]""")
  extraBodies.put("/amounts", _ => """[{"amount":1.5},{"amount":2.5}]""")
  extraBodies.put("/rows1500", _ => objs(1 to 1500))

  private def patch(id: DataSourceId, cfg: String, svc: SourceService = sourceService): CreateSourceResponse =
    await(svc.configEdit.patch(id, PatchDataSourceRequest(None, Some(cfg.parseJson.asJsObject)), dummyUser)).toOption.get

  private def stored(id: DataSourceId): RestSource = await(StoredColumns.attach(dataSourceRepo, await(dataSourceRepo.findByIdInternal(id)))).get.asInstanceOf[RestSource]
  private def schemaOf(id: DataSourceId): Map[String, String] = stored(id).inferredSchema.map(f => f.name -> f.`type`).toMap
  private val stop = PagingEarlyStop(PagingEarlyStop.PageSizeClamped, 2, Some(4), Some(2))

  "a data-shaping edit" should {
    "save, re-infer and replace the stored schema" in {
      val (_, ds) = seedWith("/rows10", None, None, "")
      val res     = patch(ds, """{"endpoint":"/named"}""")
      res.fetchError shouldBe None
      res.inferredSchema.get.fields.map(_.name) should contain("name")
      stored(ds).config.endpoint shouldBe "/named"
      schemaOf(ds).keySet should contain("name")
    }

    "keep the edit and the previous schema, and report fetchError, when the fetch fails" in {
      val (_, ds) = seedWith("/rows10", None, None, "")
      patch(ds, """{"endpoint":"/named"}""")
      val res = patch(ds, """{"endpoint":"/fail"}""")
      res.fetchError.isDefined shouldBe true
      res.inferredSchema shouldBe None
      stored(ds).config.endpoint shouldBe "/fail"
      schemaOf(ds).keySet should contain("name")
    }

    "report an exception thrown by inference as fetchError, with the edit saved" in {
      val throwing = new RestApiConnectorDriver() {
        override def inferSchema(config: RestApiConfig, ctx: ConnectorResolveContext, rh: String => Try[Array[InetAddress]], ib: (String, InetAddress) => Boolean)(implicit e: ExecutionContext): Future[Either[String, InferredSchema]] =
          Future.failed(new IllegalStateException("boom"))
      }
      val (_, ds) = seedWith("/rows10", None, None, "")
      val res     = patch(ds, """{"endpoint":"/named"}""", new SourceService(dataSourceRepo, throwing, connectorRepo = stubConnectorRepo))
      res.fetchError.isDefined shouldBe true
      stored(ds).config.endpoint shouldBe "/named"
    }

    "re-detect a column type that was overridden at create" in {
      val (_, ds) = seedWith("/rows10", None, None, "")
      await(dataSourceRepo.upsertInferredSchema(stored(ds),Vector(SchemaField("amount", "string")), Instant.now(), dummyUser))
      schemaOf(ds) shouldBe Map("amount" -> "string")
      patch(ds, """{"endpoint":"/amounts"}""")
      schemaOf(ds)("amount") should not be "string"
    }

    "not fetch when the shaping value is unchanged" in {
      val (_, ds) = seedWith("/rows10", None, None, "")
      log.clear()
      val res = patch(ds, """{"endpoint":"/rows10","rowCap":2000}""")
      (res.inferredSchema, res.fetchError, log.size) shouldBe ((None, None, 0))
    }
  }

  "the row-cap advisory" should {
    // HEL-2235 GUARD (green on base): the Edit settings form shows this field, so a re-read's answer must carry it.
    "be carried by an edit whose re-read found more rows than the cap, and not by a failed re-read" in {
      val (_, ds) = seedWith("/rows10", None, None, "")
      val over    = patch(ds, """{"endpoint":"/rows1500"}""")
      over.fetchError shouldBe None
      over.rowCapNotice.getOrElse(fail("no rowCapNotice")) should (include("held 1500 rows") and include("1000-row run cap"))
      val failed = patch(ds, """{"endpoint":"/fail"}""")
      failed.fetchError.isDefined shouldBe true
      failed.rowCapNotice shouldBe None
    }
  }

  "a tuning-only edit" should {
    "make no request to the source and carry neither inferredSchema nor fetchError" in {
      val (_, ds) = seedWith("/rows10", None, None, "")
      log.clear()
      val res = patch(ds, """{"rowCap":5000,"maxResponseBytes":1048576,"pagination":{"style":"link"},"rateLimit":{"maxRetries":1}}""")
      (res.inferredSchema, res.fetchError, log.size) shouldBe ((None, None, 0))
    }
  }

  "the paging warning" should {
    "be cleared by a pagination edit and not restored by a read that finished before it" in {
      val (_, ds) = seedWith("/rows10", Some(pageClamp), None, "")
      await(dataSourceRepo.applyPagingObservationsInternal(Seq(PagingObservation(ds, "n", Some(stop), Instant.now().minusSeconds(5)))))
      withWarning(sourceJson(ds)) shouldBe true
      patch(ds, """{"pagination":{"style":"link"}}""")
      withWarning(sourceJson(ds)) shouldBe false
      await(dataSourceRepo.applyPagingObservationsInternal(Seq(PagingObservation(ds, "n", Some(stop), Instant.now().minusSeconds(1)))))
      withWarning(sourceJson(ds)) shouldBe false
    }

    "be cleared by a rowCap edit, but kept by an edit of neither pagination nor rowCap" in {
      val (_, ds) = seedWith("/rows10", Some(pageClamp), None, "")
      await(dataSourceRepo.applyPagingObservationsInternal(Seq(PagingObservation(ds, "n", Some(stop), Instant.now().minusSeconds(5)))))
      patch(ds, """{"rateLimit":{"maxRetries":1}}""")
      withWarning(sourceJson(ds)) shouldBe true
      patch(ds, """{"rowCap":2000}""")
      withWarning(sourceJson(ds)) shouldBe false
    }

    "be set again by a later run that still stops early" in {
      val (pid, ds) = seed("/clamp", pageClamp)
      run(pid)
      sourceJsonWhen(ds)(withWarning)
      patch(ds, """{"maxResponseBytes":1048576,"rowCap":2000}""")
      withWarning(sourceJson(ds)) shouldBe false
      Thread.sleep(20)
      run(pid)
      withWarning(sourceJsonWhen(ds)(withWarning)) shouldBe true
    }
  }

  "the next run" should {
    "read at the new row cap" in {
      val (pid, ds) = seedWith("/rows1500", None, None, "")
      run(pid).rowCount shouldBe 1000
      patch(ds, """{"rowCap":2000}""")
      run(pid).rowCount shouldBe 1500
    }
  }
}
