package com.helio.services.sources

import com.helio.api.protocols.sources.{CreateSourceRequest, RestApiConfigPayload, SqlCreateSourceRequest, SqlSourceConfigPayload}
import com.helio.domain.connectors.LargeReadGate
import com.helio.domain.model.{DataSourceId, DataSourceKind, RestSource, SqlSource}
import com.helio.infrastructure.storage.LocalFileSystem
import com.helio.testsupport.PagingRunHarness
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import java.net.InetAddress
import java.nio.file.Paths
import scala.concurrent.duration.DurationInt
import scala.concurrent.Promise

/** HEL-1012: (1) an ACCEPTED `rowCap` / `maxResponseBytes` survives creation (REST bare url, REST connectorId, SQL) and is what a later read finds, and (2)
 *  the source sample route (the pipeline editor's draft preview) surfaces the curated limit errors instead of "Failed to read source". */
class RowCapCreateAndSampleSpec extends AnyWordSpec with Matchers with PagingRunHarness {

  private val gate = new LargeReadGate(permits = 1, acquireTimeout = 300.millis)
  override protected def largeReadGate: LargeReadGate = gate

  private val tenMiB = 10L * 1024L * 1024L
  extraBodies.put("/rows10", _ => objs(1 to 10))
  extraBodies.put("/dense", _ => (1 to 800000).map(_ => "1").mkString("[", ",", "]"))

  private val admitLocalhost: (String, InetAddress) => Boolean =
    (host, addr) => if (host == "localhost") false else ContentSourceSupport.isBlockedAddress(addr)

  private def sampler = new SourceSampleService(
    dataSourceRepo, new LocalFileSystem(Paths.get("/")), driver, typedSystem, ContentSourceSupport.defaultResolveHost, admitLocalhost, null, null
  )

  private def limits = (Some(JsNumber(2000)): Option[JsValue], Some(JsNumber(tenMiB)): Option[JsValue])

  "creating a REST source with limits" should {
    "keep both on the bare-url plan" in {
      val (cap, bytes) = limits
      val payload = RestApiConfigPayload(url = Some(s"http://localhost:$port/rows10"), rowCap = cap, maxResponseBytes = bytes)
      val plan    = await(sourceService.validateRestCreate(CreateSourceRequest("n", DataSourceKind.RestApi, payload, None), dummyUser)).toOption.get
      plan.config.rowCap shouldBe Some(2000)
      plan.config.maxResponseBytes shouldBe Some(tenMiB)
    }

    "store both through a connectorId create and read them back" in {
      val (cap, bytes) = limits
      val payload  = RestApiConfigPayload(connectorId = Some("c-plain"), endpoint = Some("/rows10"), rowCap = cap, maxResponseBytes = bytes)
      val created  = await(sourceService.createRest(CreateSourceRequest("created-rest", DataSourceKind.RestApi, payload, None), dummyUser)).toOption.get
      val stored   = await(dataSourceRepo.findByIdInternal(DataSourceId(created.source.id))).get.asInstanceOf[RestSource]
      stored.config.rowCap shouldBe Some(2000)
      stored.config.maxResponseBytes shouldBe Some(tenMiB)
    }
  }

  "creating a SQL source with a rowCap" should {
    "store it and read it back" in {
      val service = new SourceService(dataSourceRepo, driver, connectorRepo = null, sqlResolveHost = ContentSourceSupport.defaultResolveHost, sqlIsBlocked = admitLocalhost)
      val cfg     = SqlSourceConfigPayload("postgresql", "localhost", embeddedPostgres.getPort, "postgres", "postgres", "postgres", "SELECT 1 AS one", Some(JsNumber(2500)))
      val created = await(service.createSql(SqlCreateSourceRequest("created-sql", DataSourceKind.Sql, cfg), dummyUser)).toOption.get
      await(dataSourceRepo.findByIdInternal(DataSourceId(created.source.id))).get.asInstanceOf[SqlSource].config.rowCap shouldBe Some(2500)
    }
  }

  "the source sample route" should {
    "name the value budget when an opt-in body holds too many JSON values" in {
      val (_, ds) = seedWith("/dense", None, None, s""","maxResponseBytes":$tenMiB""")
      val left    = await(sampler.sample(ds, dummyUser))
      left.left.toOption.get.message should (include("too many JSON values") and include("paged-dense"))
    }

    "say the server is busy while the only permit is held" in {
      val (_, ds) = seedWith("/rows10", None, None, s""","maxResponseBytes":$tenMiB""")
      val held    = Promise[Either[String, Unit]]()
      gate.withPermit(tenMiB, 8L * 1024L * 1024L)(held.future)
      try await(sampler.sample(ds, dummyUser)).left.toOption.get.message should include("Server busy with other large source reads")
      finally held.success(Right(()))
    }

    "name the source and the ceiling for a stored rowCap over it" in {
      val (_, ds) = seedWith("/rows10", None, None, ""","rowCap":25001""")
      await(sampler.sample(ds, dummyUser)).left.toOption.get.message should (include("paged-rows10") and include("25000"))
    }

    "still sample a plain source" in {
      val (_, ds) = seedWith("/rows10", None, None, "")
      await(sampler.sample(ds, dummyUser)).toOption.get.rows should have size 10
    }
  }
}
