package com.helio.services.sources

import com.helio.api.protocols.sources.{PatchDataSourceRequest, SqlCreateSourceRequest, SqlSourceConfigPayload}
import com.helio.domain.model._
import com.helio.services.ServiceError
import com.helio.testsupport.PagingRunHarness
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import java.net.InetAddress
import java.util.UUID

/** HEL-1907: the owner's config merge-patch (`SourceConfigEditService.patch`) -- merge from the STORED config, validation by the create rules,
 *  create-only and unknown keys, access, and secrets. Over a real embedded Postgres, a stub REST host and the real driver. Re-inference and the
 *  paging warning live in [[SourceConfigEditReinferSpec]]. */
class SourceConfigEditSpec extends AnyWordSpec with Matchers with PagingRunHarness {

  extraBodies.put("/rows10", _ => objs(1 to 10))

  private val stranger = AuthenticatedUser(UserId("00000000-0000-0000-0000-000000000002"))
  private val admitLocalhost: (String, InetAddress) => Boolean =
    (host, addr) => if (host == "localhost") false else ContentSourceSupport.isBlockedAddress(addr)

  private def patch(id: DataSourceId, cfg: String, name: Option[String] = None, user: AuthenticatedUser = dummyUser, svc: Option[SourceService] = None) =
    await(svc.getOrElse(sourceService).configEdit.patch(id, PatchDataSourceRequest(name, Some(cfg.parseJson.asJsObject)), user))

  private def rest(id: DataSourceId): RestApiConfig = await(dataSourceRepo.findByIdInternal(id)).get.asInstanceOf[RestSource].config
  private def refused(r: Either[ServiceError, _]): String = r.left.toOption.get.asInstanceOf[ServiceError.BadRequest].message

  private def newSql(query: String = "SELECT 1 AS one"): (SourceService, DataSourceId) = {
    val svc = new SourceService(dataSourceRepo, driver, connectorRepo = stubConnectorRepo, sqlResolveHost = ContentSourceSupport.defaultResolveHost, sqlIsBlocked = admitLocalhost)
    val cfg = SqlSourceConfigPayload("postgresql", "localhost", embeddedPostgres.getPort, "postgres", "postgres", "postgres", query, Some(JsNumber(2500)))
    (svc, DataSourceId(await(svc.createSql(SqlCreateSourceRequest("edit-sql", DataSourceKind.Sql, cfg), dummyUser)).toOption.get.source.id))
  }

  "a config patch on a REST source" should {
    "keep every key it does not name, and set the named one" in {
      val (_, ds) = seedWith("/rows10", None, None, ""","rowCap":2000,"rateLimit":{"maxRetries":2},"headers":{"X-A":"1"}""")
      patch(ds, """{"pagination":{"style":"link"}}""").isRight shouldBe true
      val c = rest(ds)
      c.pagination.isDefined shouldBe true
      (c.rowCap, c.rateLimit.isDefined, c.headers, c.endpoint, c.connectorId) shouldBe ((Some(2000), true, Map("X-A" -> "1"), "/rows10", "c-plain"))
    }

    "leave a source that has no pagination without it when another key is edited" in {
      val (_, ds) = seedWith("/rows10", None, None, "")
      patch(ds, """{"rowCap":5000}""").isRight shouldBe true
      rest(ds).pagination shouldBe None
      rest(ds).rowCap shouldBe Some(5000)
    }

    "reset a tuning key to its default on null" in {
      val (_, ds) = seedWith("/rows10", Some("""{"style":"link"}"""), None, ""","rowCap":5000,"maxResponseBytes":1048576,"rateLimit":{"maxRetries":2}""")
      patch(ds, """{"rowCap":null,"maxResponseBytes":null,"pagination":null,"rateLimit":null}""").isRight shouldBe true
      val c = rest(ds)
      (c.rowCap, c.maxResponseBytes, c.pagination, c.rateLimit) shouldBe ((None, None, None, None))
    }

    "store a name and a config together in one response" in {
      val (_, ds) = seedWith("/rows10", None, None, "")
      val res     = patch(ds, """{"rowCap":2000}""", name = Some("renamed")).toOption.get
      res.source.name shouldBe "renamed"
      rest(ds).rowCap shouldBe Some(2000)
    }

    "refuse a blank name and write nothing" in {
      val (_, ds) = seedWith("/rows10", None, None, "")
      refused(patch(ds, """{"rowCap":2000}""", name = Some("  "))) should include("name")
      rest(ds).rowCap shouldBe None
    }

    "refuse an empty config" in {
      val (_, ds) = seedWith("/rows10", None, None, "")
      refused(patch(ds, "{}")) should include("at least one field")
    }

    "name a create-only key as not changeable, and write nothing" in {
      val (_, ds) = seedWith("/rows10", None, None, "")
      Seq("connectorId", "url", "auth", "dialect", "host", "port", "database", "user", "password").foreach { key =>
        val msg = refused(patch(ds, s"""{"$key":"x"}"""))
        withClue(key)(msg should (include(key) and include("cannot be changed after the source is created")))
      }
      rest(ds).connectorId shouldBe "c-plain"
    }

    "name an unknown key" in {
      val (_, ds) = seedWith("/rows10", None, None, "")
      refused(patch(ds, """{"frobnicate":1}""")) should include("unknown config field frobnicate")
    }

    "refuse out-of-range or wrongly typed values naming the field, never clamping" in {
      val (_, ds) = seedWith("/rows10", None, None, ""","rowCap":2000""")
      Seq(
        "rowCap" -> """{"rowCap":25001}""", "rowCap" -> """{"rowCap":0}""", "rowCap" -> """{"rowCap":"many"}""",
        "maxResponseBytes" -> """{"maxResponseBytes":"big"}""", "maxResponseBytes" -> """{"maxResponseBytes":16777217}""",
        "pagination" -> """{"pagination":{"style":"bogus"}}""", "rateLimit" -> """{"rateLimit":{"maxRetries":11}}""",
        "headers" -> """{"headers":5}""", "queryParams" -> """{"queryParams":"x"}""", "parameters" -> """{"parameters":[1]}""",
        "endpoint" -> """{"endpoint":null}""", "method" -> """{"method":null}""", "endpoint" -> """{"endpoint":7}"""
      ).foreach { case (field, body) => withClue(body)(refused(patch(ds, body)) should include(field)) }
      rest(ds).rowCap shouldBe Some(2000)
    }

    "refuse a body on a GET exactly as create does" in {
      val (_, ds) = seedWith("/rows10", None, None, "")
      refused(patch(ds, """{"body":"{}"}""")) should include("A request body cannot be sent with a GET request")
    }

    "refuse every config edit while a stored limit is over the ceiling, but accept a patch that also fixes it" in {
      val (_, ds) = seedWith("/rows10", None, None, ""","rowCap":25001""")
      refused(patch(ds, """{"rateLimit":{"maxRetries":1}}""")) should include("rowCap")
      patch(ds, """{"rowCap":2000,"rateLimit":{"maxRetries":1}}""").isRight shouldBe true
    }

    "keep an endpoint that tries to leave the connector host on the connector host" in {
      val (_, ds) = seedWith("/rows10", None, None, "")
      Seq("@evil.example/x", "//evil.example/x").foreach { ep =>
        log.clear()
        patch(ds, s"""{"endpoint":"$ep"}""")
        withClue(ep)(requestsTo("/").exists(_.contains("evil.example")) shouldBe true)
      }
    }
  }

  "a config patch" should {
    "give a stranger and an unknown id the same 404 as a rename, and write nothing" in {
      val (_, ds) = seedWith("/rows10", None, None, "")
      val denied  = patch(ds, """{"rowCap":2000}""", user = stranger)
      denied shouldBe Left(ServiceError.NotFound("Data source not found"))
      patch(DataSourceId("no-such-source"), """{"rowCap":2000}""") shouldBe denied
      rest(ds).rowCap shouldBe None
    }

    "be refused for a source type with no editable config" in {
      val ds = DataSourceId(UUID.randomUUID().toString)
      import slick.jdbc.PostgresProfile.api._
      await(db.run(sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at)
        VALUES (${ds.value}, 'dset', 'dataset', '{}', ${dummyUser.id.value}::uuid, now(), now())"""))
      refused(patch(ds, """{"rowCap":2000}""")) should include("config")
    }
  }

  "a config patch on a SQL source" should {
    "edit the query and the row cap, keep the password stored and show it masked" in {
      val (svc, ds) = newSql()
      val res       = patch(ds, """{"query":"SELECT 2 AS two","rowCap":3000}""", svc = Some(svc)).toOption.get
      val stored    = await(dataSourceRepo.findByIdInternal(ds)).get.asInstanceOf[SqlSource].config
      (stored.query, stored.rowCap, stored.password) shouldBe (("SELECT 2 AS two", Some(3000), "postgres"))
      res.source.toJson.compactPrint should (include("\"password\":\"***\"") and not include "\"password\":\"postgres\"")
    }

    "refuse a write query with the message create gives, and keep the stored query" in {
      val (svc, ds) = newSql()
      val cfg       = SqlSourceConfigPayload("postgresql", "localhost", embeddedPostgres.getPort, "postgres", "postgres", "postgres", "DELETE FROM t")
      val create    = svc.validateSqlCreate(SqlCreateSourceRequest("x", DataSourceKind.Sql, cfg)).left.toOption.get.asInstanceOf[ServiceError.BadRequest].message
      refused(patch(ds, """{"query":"DELETE FROM t"}""", svc = Some(svc))) shouldBe create
      await(dataSourceRepo.findByIdInternal(ds)).get.asInstanceOf[SqlSource].config.query shouldBe "SELECT 1 AS one"
    }

    "refuse a connection field and a rowCap out of range" in {
      val (svc, ds) = newSql()
      refused(patch(ds, """{"password":"x"}""", svc = Some(svc))) should include("cannot be changed after the source is created")
      refused(patch(ds, """{"host":"db.example"}""", svc = Some(svc))) should include("host")
      refused(patch(ds, """{"rowCap":25001}""", svc = Some(svc))) should include("rowCap")
      refused(patch(ds, """{"endpoint":"/x"}""", svc = Some(svc))) should include("endpoint")
    }
  }
}
