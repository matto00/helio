package com.helio.services.sources

import com.helio.api.protocols.sources.{DataSourceConfigCodec, RestApiConfigPayload, SqlInferRequest, SqlSourceConfigPayload}
import com.helio.domain.model.{DataSourceId, SqlSourceConfig}
import com.helio.domain.connectors.LargeReadGate
import com.helio.domain.engine.SourceReadLimits
import com.helio.infrastructure.storage.LocalFileSystem
import com.helio.services.ServiceError
import com.helio.testsupport.{PagingRunHarness, SqlTestTls}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile
import spray.json._

import java.net.InetAddress
import java.nio.file.Paths
import java.util.UUID
import scala.concurrent.duration.DurationInt
import scala.concurrent.Promise

/** HEL-1964: the source routes that read a source (sample, source preview, refresh, infer) answer one status per refusal class with the curated
 *  message in full: 422 for a body over `maxResponseBytes`, a stored out-of-range `maxResponseBytes`, `maxRequests` and a SQL over-buffer read; 503 with a
 *  retry-after for a busy gate. They were 502. The SQL cases run a real over-buffer query against the test Postgres. */
class SourceReadLimitSourceStatusSpec extends AnyWordSpec with Matchers with PagingRunHarness {

  private val gate = new LargeReadGate(permits = 1, acquireTimeout = 300.millis)
  override protected def largeReadGate: LargeReadGate = gate

  private val tenMiB  = 10L * 1024L * 1024L
  private val bodyMsg = "The response body is larger than the 8388608-byte limit; raise the source's maxResponseBytes (at most 16777216) or narrow the response"
  private val maxReq  = "Pagination did not finish within maxRequests (2 requests) and the source has more pages; raise maxRequests (at most 100) or narrow the query"
  private val endless = """{"style":"page","pageSizeParam":"size","pageSize":5,"maxRequests":2}"""
  private val storedOver =
    "A stored maxResponseBytes of 99999999999 is outside the allowed range: maxResponseBytes must be an integer from 1 to 16777216"
  private val sqlMsg  = SourceReadLimits.sqlPostgresFetchMessage(SourceReadLimits.SqlFetchBufferBytes)
  private val overBuffer = "select repeat(md5('w3'), 3276800) as t"

  private def wide(n: Int, width: Int): String = (1 to n).map(i => s"""{"id":$i,"pad":"${"x" * width}"}""").mkString("[", ",", "]")
  extraBodies.put("/body9mib", _ => wide(9000, 1000))
  extraBodies.put("/endless", _ => objs(1 to 5))
  extraBodies.put("/rows10", _ => objs(1 to 10))

  private val admitLocalhost: (String, InetAddress) => Boolean =
    (host, addr) => if (host == "localhost") false else ContentSourceSupport.isBlockedAddress(addr)

  private def sampler = new SourceSampleService(
    dataSourceRepo, new LocalFileSystem(Paths.get("/")), driver, typedSystem, ContentSourceSupport.defaultResolveHost, admitLocalhost, null, null
  )

  private def sqlService = new SourceService(dataSourceRepo, driver, connectorRepo = null, sqlResolveHost = ContentSourceSupport.defaultResolveHost, sqlIsBlocked = admitLocalhost)

  private def sqlPayload(query: String) =
    SqlTestTls.insecure(SqlSourceConfigPayload("postgresql", "localhost", embeddedPostgres.getPort, "postgres", "postgres", "postgres", query, None))

  /** A stored `sql` source over the over-buffer query (owner = the dummy user), as preview and refresh read it. */
  private def seedSql(query: String): DataSourceId = {
    import PostgresProfile.api._
    val id  = UUID.randomUUID().toString
    val cfg = DataSourceConfigCodec.encodeSql(SqlTestTls.insecure(SqlSourceConfig("postgresql", "localhost", embeddedPostgres.getPort, "postgres", "postgres", "postgres", query, None)))
    await(db.run(sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at)
             VALUES ($id, 'sql-over', 'sql', $cfg, '00000000-0000-0000-0000-000000000001'::uuid, '2026-01-01T00:00:00Z', '2026-01-01T00:00:00Z')"""))
    DataSourceId(id)
  }

  private def holding[A](body: => A): A = {
    val held  = Promise[Either[String, Unit]]()
    val gated = gate.withPermit(tenMiB, 8L * 1024L * 1024L)(held.future)
    try body finally { held.success(Right(())); await(gated) }
  }

  private def byConnector(endpoint: String, raised: Boolean = false) =
    RestApiConfigPayload(connectorId = Some("c-plain"), endpoint = Some(endpoint), maxResponseBytes = if (raised) Some(JsNumber(tenMiB)) else None)
  private def byUrl(endpoint: String, raised: Boolean = false) =
    RestApiConfigPayload(url = Some(s"http://localhost:$port$endpoint"), maxResponseBytes = if (raised) Some(JsNumber(tenMiB)) else None)

  "GET /api/data-sources/:id/sample" should {
    "answer 422 for a body over the limit" in {
      val (_, ds) = seedWith("/body9mib", None, None, "")
      await(sampler.sample(ds, dummyUser)) shouldBe Left(ServiceError.UnprocessableEntity(s"""Source "paged-body9mib": $bodyMsg"""))
    }

    "answer 422 for maxRequests" in {
      val (_, ds) = seedWith("/endless", Some(endless), None, "")
      await(sampler.sample(ds, dummyUser)) shouldBe Left(ServiceError.UnprocessableEntity(s"""Source "paged-endless": $maxReq"""))
    }

    "answer 503 with the retry-after while the only large-read permit is held" in {
      val (_, ds) = seedWith("/rows10", None, None, s""","maxResponseBytes":$tenMiB""")
      holding {
        await(sampler.sample(ds, dummyUser)) shouldBe
          Left(ServiceError.ServiceUnavailable(s"""Source "paged-rows10": ${LargeReadGate.BusyMessage}""", SourceReadLimits.BusyRetryAfterSeconds))
      }
    }
  }

  "GET /api/sources/:id/preview" should {
    "answer 422 for a body over the limit" in {
      val (_, ds) = seedWith("/body9mib", None, None, "")
      await(sourceService.preview(ds, dummyUser)) shouldBe Left(ServiceError.UnprocessableEntity(s"""Source "paged-body9mib": $bodyMsg"""))
    }

    "answer 422 for a stored out-of-range maxResponseBytes" in {
      val (_, ds) = seedWith("/rows10", None, None, ""","maxResponseBytes":99999999999""")
      await(sourceService.preview(ds, dummyUser)) shouldBe Left(ServiceError.UnprocessableEntity(s"""Source "paged-rows10": $storedOver"""))
    }

    "answer 503 with the retry-after while the only large-read permit is held" in {
      val (_, ds) = seedWith("/rows10", None, None, s""","maxResponseBytes":$tenMiB""")
      holding {
        await(sourceService.preview(ds, dummyUser)) shouldBe
          Left(ServiceError.ServiceUnavailable(s"""Source "paged-rows10": ${LargeReadGate.BusyMessage}""", SourceReadLimits.BusyRetryAfterSeconds))
      }
    }

    "answer 422 for a SQL source whose rows are over the fetch limit" in {
      await(sqlService.preview(seedSql(overBuffer), dummyUser)) shouldBe Left(ServiceError.UnprocessableEntity(sqlMsg))
    }
  }

  "POST /api/sources/:id/refresh" should {
    "answer 422 for a REST body over the limit" in {
      val (_, ds) = seedWith("/body9mib", None, None, "")
      await(sourceService.refresh(ds, dummyUser)) shouldBe Left(ServiceError.UnprocessableEntity(bodyMsg))
    }

    "answer 422 for a SQL source whose rows are over the fetch limit" in {
      await(sqlService.refresh(seedSql(overBuffer), dummyUser)) shouldBe Left(ServiceError.UnprocessableEntity(sqlMsg))
    }
  }

  "POST /api/sources/infer" should {
    "answer 422 for a REST body over the limit through a connectorId" in {
      await(sourceService.inferRest(byConnector("/body9mib"), dummyUser)) shouldBe Left(ServiceError.UnprocessableEntity(bodyMsg))
    }

    "answer 422 for a REST body over the limit through a bare url" in {
      await(sourceService.inferRest(byUrl("/body9mib"), dummyUser)) shouldBe Left(ServiceError.UnprocessableEntity(bodyMsg))
    }

    "answer 503 with the retry-after for a busy bare-url read" in {
      holding {
        await(sourceService.inferRest(byUrl("/rows10", raised = true), dummyUser)) shouldBe
          Left(ServiceError.ServiceUnavailable(LargeReadGate.BusyMessage, SourceReadLimits.BusyRetryAfterSeconds))
      }
    }

    "answer 422 for a SQL query whose rows are over the fetch limit" in {
      await(sqlService.inferSql(SqlInferRequest("sql", sqlPayload(overBuffer)))) shouldBe Left(ServiceError.UnprocessableEntity(sqlMsg))
    }
  }
}
