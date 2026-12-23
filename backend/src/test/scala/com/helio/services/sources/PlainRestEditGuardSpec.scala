package com.helio.services.sources

import com.helio.api.protocols.sources.PatchDataSourceRequest
import com.helio.domain.model._
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.audit.AuditEventRepository
import com.helio.services.audit.AuditService
import com.helio.testsupport.PagingRunHarness
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile
import spray.json._
import spray.json.DefaultJsonProtocol._

/** HEL-2227 2.8 GUARDS (green today, each shown failable by a recorded mutation, see evidence/mutations.md): a plain REST source (a connectorId source on a
 *  real connector repository, not Sheets) keeps its audit `changedKeys` and its fetch behaviour after the Sheets edit rules went in. Nothing in the suite
 *  asserted the audit keys of a plain REST edit before this. */
class PlainRestEditGuardSpec extends AnyWordSpec with Matchers with PagingRunHarness {

  extraBodies.put("/rows10", _ => objs(1 to 10))
  extraBodies.put("/named", _ => """[{"id":1,"name":"a"}]""")

  private lazy val auditRepo = new AuditEventRepository(new DbContext(db, db))
  private lazy val audited =
    new SourceService(dataSourceRepo, driver, auditService = new AuditService(auditRepo), connectorRepo = stubConnectorRepo)

  override def beforeAll(): Unit = {
    super.beforeAll()
    import PostgresProfile.api._
    val id = dummyUser.id.value
    await(db.run(sqlu"""INSERT INTO users (id, email, created_at) VALUES ($id::uuid, ${s"$id@hel2227.test"}, now()) ON CONFLICT DO NOTHING"""))
  }

  private def edit(id: DataSourceId, cfg: String): Unit =
    await(audited.configEdit.patch(id, PatchDataSourceRequest(None, Some(cfg.parseJson.asJsObject)), dummyUser)).isRight shouldBe true

  private def changedKeys(id: DataSourceId): Vector[String] =
    (1 to 50).iterator.map { _ =>
      Thread.sleep(100)
      await(auditRepo.findByActor(dummyUser.id, dummyUser.id)).filter(e => e.resourceId.contains(id.value) && e.action == "data_source.update")
    }.find(_.nonEmpty).map(_.head.metadata.asJsObject.fields("changedKeys").convertTo[Vector[String]]).getOrElse(Vector.empty)

  "GUARD: a plain REST connectorId source" should {
    "audit changedKeys == [rowCap] and make no fetch for a rowCap-only edit" in {
      val (_, ds) = seedWith("/rows10", None, None, "")
      log.clear()
      edit(ds, """{"rowCap":2000}""")
      changedKeys(ds) shouldBe Vector("rowCap")
      log.size shouldBe 0
    }

    "audit changedKeys == [endpoint], store the endpoint and fetch once for an endpoint-only edit" in {
      val (_, ds) = seedWith("/rows10", None, None, "")
      log.clear()
      edit(ds, """{"endpoint":"/named"}""")
      changedKeys(ds) shouldBe Vector("endpoint")
      await(dataSourceRepo.findByIdInternal(ds)).get.asInstanceOf[RestSource].config.endpoint shouldBe "/named"
      log.size shouldBe 1
    }
  }
}
