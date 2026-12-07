package com.helio.services.pipelines

import com.helio.api.protocols.sources.{SqlInferRequest, SqlSourceConfigPayload}
import com.helio.domain.connectors.{FakePgTlsServer, SqlTls}
import com.helio.domain.model.{DataSourceId, PipelineId}
import com.helio.infrastructure.storage.LocalFileSystem
import com.helio.services.ServiceError
import com.helio.services.sources.{ContentSourceSupport, SourceSampleService, SourceService}
import com.helio.testsupport.PagingRunHarness
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile
import spray.json._
import spray.json.DefaultJsonProtocol._

import java.net.InetAddress
import java.nio.file.Paths
import java.util.UUID

/** HEL-1864 D4/D6: a `verify` SQL source whose server offers no TLS is refused with the curated message on every engine surface (real run,
 *  dry run, sample) and on the connector-failure surfaces (preview, refresh, infer): 422 each, and a run's errorLog is
 *  `Source "<name>": <message>`. Real services over embedded Postgres; the "database" is a fake that answers `N` to the SSLRequest. */
class SqlTlsRunStatusSpec extends AnyWordSpec with Matchers with PagingRunHarness {

  private val fake = new FakePgTlsServer(None)
  override def afterAll(): Unit = { fake.close(); super.afterAll() }

  private val OwnerId = "00000000-0000-0000-0000-000000000001"
  private val name    = "tls-sql"
  private val msg     = SqlTls.RefusedMessage

  private val admitLocalhost: (String, InetAddress) => Boolean =
    (host, addr) => if (host == "localhost") false else ContentSourceSupport.isBlockedAddress(addr)

  private def sampler = new SourceSampleService(
    dataSourceRepo, new LocalFileSystem(Paths.get("/")), driver, typedSystem, ContentSourceSupport.defaultResolveHost, admitLocalhost, null, null
  )
  private def sqlService = new SourceService(dataSourceRepo, driver, connectorRepo = null, sqlResolveHost = ContentSourceSupport.defaultResolveHost, sqlIsBlocked = admitLocalhost)

  private def seedSql(): DataSourceId = {
    import PostgresProfile.api._
    val id  = UUID.randomUUID().toString
    val cfg = s"""{"dialect":"postgresql","host":"localhost","port":${fake.port},"database":"postgres","user":"u","password":"p","query":"SELECT 1","tlsMode":"verify"}"""
    await(db.run(sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at)
             VALUES ($id, $name, 'sql', $cfg, $OwnerId::uuid, '2026-01-01T00:00:00Z', '2026-01-01T00:00:00Z')"""))
    DataSourceId(id)
  }

  private def seedPipeline(ds: DataSourceId) = {
    import PostgresProfile.api._
    val pid    = UUID.randomUUID().toString
    val stepId = UUID.randomUUID().toString
    await(db.run(DBIO.seq(
      sqlu"""INSERT INTO pipelines (id, name, created_at, updated_at) VALUES ($pid, 'pipe', now(), now())""",
      sqlu"""INSERT INTO pipeline_roots (id, pipeline_id, data_source_id, position) VALUES ($pid, $pid, ${ds.value}, 0)""",
      sqlu"""INSERT INTO pipeline_steps (id, pipeline_id, position, op, config, enabled, created_at, updated_at, parent_step_id, root_id)
             VALUES ($stepId, $pid, 0, 'limit', '{"count":2000}', true, now(), now(), NULL, $pid)"""
    )))
    PipelineId(pid)
  }

  "a verify SQL source refused for TLS" should {

    "fail a real run with 422 and a source-named errorLog" in {
      val pid = seedPipeline(seedSql())
      runEither(pid) shouldBe Left(ServiceError.UnprocessableEntity(s"""Source "$name": $msg"""))
      historyJson(pid).fields("errorLog").convertTo[String] shouldBe s"""Source "$name": $msg"""
    }

    "fail a dry run with 422 and the message" in {
      val pid = seedPipeline(seedSql())
      runEither(pid, dry = true) shouldBe Left(ServiceError.UnprocessableEntity(s"""Source "$name": $msg"""))
    }

    "answer the sample route with 422" in {
      await(sampler.sample(seedSql(), dummyUser)) shouldBe Left(ServiceError.UnprocessableEntity(s"""Source "$name": $msg"""))
    }

    "answer preview with 422" in {
      await(sqlService.preview(seedSql(), dummyUser)) shouldBe Left(ServiceError.UnprocessableEntity(msg))
    }

    "answer refresh with 422" in {
      await(sqlService.refresh(seedSql(), dummyUser)) shouldBe Left(ServiceError.UnprocessableEntity(msg))
    }

    "answer infer with 422" in {
      val payload = SqlSourceConfigPayload("postgresql", "localhost", fake.port, "postgres", "u", "p", "SELECT 1", tlsMode = Some(JsString("verify")))
      await(sqlService.inferSql(SqlInferRequest("sql", payload))) shouldBe Left(ServiceError.UnprocessableEntity(msg))
    }
  }
}
