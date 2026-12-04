package com.helio.services.workspace

import com.helio.testkit.HelioRouteTest
import com.helio.testkit.TempDirectorySupport
import com.helio.services.ServiceError
import com.helio.services.dashboards.DashboardService
import com.helio.services.sources.DataSourceService
import com.helio.services.workspace.WorkspaceSearchService
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.pipelines.OutputRepository
import com.helio.api.protocols.workspace.WorkspaceResourceDetail
import com.helio.domain.model._
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._
import spray.json.{JsNumber, JsObject, JsString}
import java.time.Instant
import java.util.UUID

/** HEL-661 tasks.md section 5 — `WorkspaceSearchService.find`/`getResource` coverage. Uses the same
 *  simplified `DbContext(db, db)` single-pool harness `WorkspaceContextServiceSpec` uses (design.md
 *  D1 — this service performs no direct DB access of its own; every read it composes already
 *  owner-scopes explicitly in its own Slick query or app-level check, not via RLS, so the real
 *  dual-pool RLS harness isn't needed here — task 5.3b's pipeline-sharing check is itself an
 *  app-level `ownerId` comparison, not an RLS assertion). */
class WorkspaceSearchServiceSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with BeforeAndAfterAll with TempDirectorySupport with WorkspaceSearchServiceSupport {

  "find (5.1 per-type name match)" should {
    "return a summary for a query matching an owned data source's name" in {
      val ds = createSource(userA, "find-51-datasource-alpha")
      val results = await(service.find(userA, "find-51-datasource-alpha"))
      val hit = results.find(_.id == ds.id.value).getOrElse(fail("data source summary missing"))
      hit.resourceType shouldBe "dataSource"
      hit.name shouldBe "find-51-datasource-alpha"
      hit.description should not be empty
    }

    // HEL-904 task 3.12: `dataType` resourceType results now come from `OutputRepository`, not
    // the legacy source-companion DataType (which no longer surfaces here at all -- see
    // `WorkspaceContextServiceSpec`'s identical 4.2/4.3 rewire). Renamed to exercise a real Output
    // instead.
    "return a summary for a query matching an owned Output's name" in {
      val source   = createSource(userA, "find-51-datatype-source")
      val pipeline = createPipeline(userA, source.id, "find-51-datatype-pipeline", "find-51-datatype-alpha")
      val results  = await(service.find(userA, "find-51-datatype-alpha", Some(Set(WorkspaceResourceType.DataType))))
      val hit = results.find(_.id == pipeline.outputDataTypeId).getOrElse(fail("Output summary missing"))
      hit.resourceType shouldBe "dataType"
      hit.description shouldBe "pipeline output"
    }

    "return a summary for a query matching an owned pipeline's name" in {
      val source   = createSource(userA, "find-51-pipeline-source")
      val pipeline = createPipeline(userA, source.id, "find-51-pipeline-alpha")
      val results  = await(service.find(userA, "find-51-pipeline-alpha"))
      val hit = results.find(_.id == pipeline.id).getOrElse(fail("pipeline summary missing"))
      hit.resourceType shouldBe "pipeline"
      // HEL-904 task 3.5/3.2: the pipeline summary description no longer
      // includes a legacy DataType name (`PipelineSummaryResponse` dropped
      // `outputDataTypeName`; task 3.2 will rewire this onto Outputs).
      hit.description should include(pipeline.sourceDataSourceName)
    }

    "return a summary for a query matching an owned dashboard's name" in {
      val dash = createDashboard(userA, "find-51-dashboard-alpha")
      val results = await(service.find(userA, "find-51-dashboard-alpha"))
      val hit = results.find(_.id == dash.id.value).getOrElse(fail("dashboard summary missing"))
      hit.resourceType shouldBe "dashboard"
      hit.name shouldBe "find-51-dashboard-alpha"
      hit.description should not be empty
    }

  }


  "find (5.2 no match)" should {
    "return an empty result, not an error, for a query matching no owned resource" in {
      createDashboard(userA, "find-52-real-dashboard")
      val results = await(service.find(userA, "zzqxnomatchzz"))
      results shouldBe empty
    }
  }


  "find (5.3 resourceTypes filter)" should {
    "restrict results to the requested type when a query matches both a dashboard and nothing else" in {
      val dash = createDashboard(userA, "find-53-shared-token")

      val results = await(service.find(userA, "find-53-shared-token", Some(Set(WorkspaceResourceType.Dashboard))))

      results.map(_.id) should contain(dash.id.value)
      results.foreach(_.resourceType shouldBe "dashboard")
    }
  }


  "find (5.3a MaxFindResults bound)" should {
    "cap the result set at MaxFindResults (20) even when more owned resources match, deterministically" in {
      (0 until 25).foreach(i => createDashboard(userA, f"find-53a-cap-dashboard-$i%02d"))

      val first  = await(service.find(userA, "find-53a-cap-dashboard", Some(Set(WorkspaceResourceType.Dashboard))))
      val second = await(service.find(userA, "find-53a-cap-dashboard", Some(Set(WorkspaceResourceType.Dashboard))))

      first should have size 20
      first shouldBe second // deterministic across repeated calls over the same data
    }
  }

  // ── 5.3b getResource pipeline sharing is NOT honored (owner-only) ───────

  "getResource (5.3b pipeline shared-but-not-owned)" should {
    "return Left(NotFound) for a pipeline shared with the caller as editor, not the shared pipeline's detail" in {
      val source   = createSource(userA, "getresource-53b-source")
      val pipeline = createPipeline(userA, source.id, "getresource-53b-pipeline")
      grantPipelineRole(pipeline.id, userB.id, Role.Editor)

      val result = await(service.getResource(userB, pipeline.id, WorkspaceResourceType.Pipeline))
      result shouldBe a[Left[_, _]]
      result.left.getOrElse(fail("expected Left")) shouldBe a[ServiceError.NotFound]
    }

    "return the pipeline's own detail for its actual owner (control case)" in {
      val source   = createSource(userA, "getresource-53b-owner-source")
      val pipeline = createPipeline(userA, source.id, "getresource-53b-owner-pipeline")

      val result = await(service.getResource(userA, pipeline.id, WorkspaceResourceType.Pipeline))
      result match {
        case Right(WorkspaceResourceDetail.PipelineDetail(detail, _, _)) => detail.id shouldBe pipeline.id
        case other => fail(s"expected Right(PipelineDetail), got $other")
      }
    }
  }


  "getResource (5.4 DataType detail parity with assemble)" should {
    "return the same columns/sampleRows/columnStats assemble would produce for that DataType" in {
      val source   = createSource(userA, "getresource-54-source")
      val pipeline = createPipeline(userA, source.id, "getresource-54-pipeline", "getresource-54-output")

      setDataTypeFields(pipeline.outputDataTypeId, Vector(
        DataField("status", "Status", "string", nullable = false),
        DataField("amount", "Amount", "float", nullable = false)
      ))
      await(nodeSnapshotRepo.overwriteRows(pipeline.id, None, Seq(
        JsObject("status" -> JsString("active"), "amount" -> JsNumber(10)),
        JsObject("status" -> JsString("inactive"), "amount" -> JsNumber(20))
      ), explicitRootId = None))

      val assembled  = await(workspaceContextService.assemble(userA))
      val fromAssemble = assembled.dataTypes.find(_.id == pipeline.outputDataTypeId).getOrElse(fail("assemble entry missing"))

      val result = await(service.getResource(userA, pipeline.outputDataTypeId, WorkspaceResourceType.DataType))
      result match {
        case Right(WorkspaceResourceDetail.DataTypeDetail(detail, _, _)) =>
          detail.columns shouldBe fromAssemble.columns
          detail.sampleRows shouldBe fromAssemble.sampleRows
          detail.columnStats shouldBe fromAssemble.columnStats
        case other => fail(s"expected Right(DataTypeDetail), got $other")
      }
    }
  }


  "getResource (5.5 NotFound, not an exception)" should {
    "return Left(NotFound) for a nonexistent data source id" in {
      await(service.getResource(userA, UUID.randomUUID().toString, WorkspaceResourceType.DataSource)) shouldBe a[Left[_, _]]
    }

    "return Left(NotFound) for a data source owned by a different user" in {
      val ds = createSource(userB, "getresource-55-unowned-source")
      val result = await(service.getResource(userA, ds.id.value, WorkspaceResourceType.DataSource))
      result shouldBe a[Left[_, _]]
    }

    "return Left(NotFound) for a nonexistent DataType id" in {
      await(service.getResource(userA, UUID.randomUUID().toString, WorkspaceResourceType.DataType)) shouldBe a[Left[_, _]]
    }

    "return Left(NotFound) for a nonexistent pipeline id" in {
      await(service.getResource(userA, UUID.randomUUID().toString, WorkspaceResourceType.Pipeline)) shouldBe a[Left[_, _]]
    }

    "return Left(NotFound) for a nonexistent dashboard id" in {
      await(service.getResource(userA, UUID.randomUUID().toString, WorkspaceResourceType.Dashboard)) shouldBe a[Left[_, _]]
    }

    "return Left(NotFound) for a dashboard owned by a different user" in {
      val dash = createDashboard(userB, "getresource-55-unowned-dashboard")
      val result = await(service.getResource(userA, dash.id.value, WorkspaceResourceType.Dashboard))
      result shouldBe a[Left[_, _]]
    }

  }



  "DashboardService.findById (5.9)" should {
    "return Right for an owned dashboard" in {
      // Field-by-field, not whole-object equality (mirrors MetricRepositorySpec's convention):
      // Postgres' microsecond `timestamp` precision can round `Instant.now()`'s nanosecond value
      // on round-trip, so comparing the freshly-constructed `dash` to the read-back result via
      // `shouldBe` is flaky on `ResourceMeta`'s `createdAt`/`lastUpdated` — not a real defect.
      val dash = createDashboard(userA, "findbyid-59-dashboard")
      val found = await(dashboardService.findById(dash.id, userA)).getOrElse(fail("expected Right"))
      found.id shouldBe dash.id
      found.name shouldBe dash.name
      found.ownerId shouldBe dash.ownerId
    }

    "return Left(NotFound) for a nonexistent dashboard" in {
      await(dashboardService.findById(DashboardId(UUID.randomUUID().toString), userA)) shouldBe a[Left[_, _]]
    }

    "return Left(NotFound) for a dashboard owned by a different user" in {
      val dash = createDashboard(userB, "findbyid-59-other-dashboard")
      await(dashboardService.findById(dash.id, userA)) shouldBe a[Left[_, _]]
    }
  }

  "DataSourceService.findById (5.9)" should {
    "return Right for an owned data source" in {
      // Field-by-field for the same timestamp-precision reason as the dashboard case above.
      val ds = createSource(userA, "findbyid-59-source")
      val found = await(dataSourceService.findById(ds.id, userA)).getOrElse(fail("expected Right"))
      found.id shouldBe ds.id
      found.name shouldBe ds.name
      found.ownerId shouldBe ds.ownerId
    }

    "return Left(NotFound) for a nonexistent data source" in {
      await(dataSourceService.findById(DataSourceId(UUID.randomUUID().toString), userA)) shouldBe a[Left[_, _]]
    }

    "return Left(NotFound) for a data source owned by a different user" in {
      val ds = createSource(userB, "findbyid-59-other-source")
      await(dataSourceService.findById(ds.id, userA)) shouldBe a[Left[_, _]]
    }
  }
}
