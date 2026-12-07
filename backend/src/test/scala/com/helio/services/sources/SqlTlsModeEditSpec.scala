package com.helio.services.sources

import com.helio.api.protocols.sources.{PatchDataSourceRequest, SqlCreateSourceRequest, SqlSourceConfigPayload}
import com.helio.domain.model._
import com.helio.services.ServiceError
import com.helio.testsupport.{PagingRunHarness, SqlTestTls}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import java.net.InetAddress

/** HEL-1864 D5: `tlsMode` is an editable SQL key and tuning-only: the PATCH makes no connection and answers no `fetchError`. */
class SqlTlsModeEditSpec extends AnyWordSpec with Matchers with PagingRunHarness {

  private val admitLocalhost: (String, InetAddress) => Boolean =
    (host, addr) => if (host == "localhost") false else ContentSourceSupport.isBlockedAddress(addr)

  private def newSql(): (SourceService, DataSourceId) = {
    val svc = new SourceService(dataSourceRepo, driver, connectorRepo = null, sqlResolveHost = ContentSourceSupport.defaultResolveHost, sqlIsBlocked = admitLocalhost)
    val cfg = SqlTestTls.insecure(SqlSourceConfigPayload("postgresql", "localhost", embeddedPostgres.getPort, "postgres", "postgres", "postgres", "SELECT 1 AS one", Some(JsNumber(2500))))
    (svc, DataSourceId(await(svc.createSql(SqlCreateSourceRequest("tls-edit-sql", DataSourceKind.Sql, cfg), dummyUser)).toOption.get.source.id))
  }

  private def patch(svc: SourceService, id: DataSourceId, cfg: String) =
    await(svc.configEdit.patch(id, PatchDataSourceRequest(None, Some(cfg.parseJson.asJsObject)), dummyUser))

  private def stored(id: DataSourceId): SqlSourceConfig = await(dataSourceRepo.findByIdInternal(id)).get.asInstanceOf[SqlSource].config

  "a config patch of tlsMode on a SQL source" should {
    "edit it with no read, keeping the password and the other keys" in {
      val (svc, ds) = newSql()
      val res       = patch(svc, ds, """{"tlsMode":"insecure"}""").toOption.get
      res.inferredSchema shouldBe None
      res.fetchError shouldBe None
      val c = stored(ds)
      (c.tlsMode, c.password, c.query, c.rowCap) shouldBe ((SqlTlsMode.Insecure, "postgres", "SELECT 1 AS one", Some(2500)))
      patch(svc, ds, """{"tlsMode":"verify"}""").toOption.get.fetchError shouldBe None
      stored(ds).tlsMode shouldBe SqlTlsMode.Verify
    }

    "reset to verify on null and refuse any other value, naming tlsMode" in {
      val (svc, ds) = newSql()
      patch(svc, ds, """{"tlsMode":null}""").isRight shouldBe true
      stored(ds).tlsMode shouldBe SqlTlsMode.Verify
      val msg = patch(svc, ds, """{"tlsMode":"off"}""").left.toOption.get.asInstanceOf[ServiceError.BadRequest].message
      msg should include("tlsMode")
    }
  }
}
