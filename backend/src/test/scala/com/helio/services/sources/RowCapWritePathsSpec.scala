package com.helio.services.sources

import com.helio.api.protocols.pipelines.ProposalRestApiConfig
import com.helio.api.protocols.sources.{CreateSourceRequest, RestApiConfigPayload, SqlCreateSourceRequest, SqlInferRequest, SqlSourceConfigPayload}
import com.helio.domain.engine.SourceReadLimits
import com.helio.domain.model.{AuthenticatedUser, DataSourceKind, UserId}
import com.helio.infrastructure.persistence.sources.ConnectorRepository
import com.helio.services.ServiceError
import com.helio.services.pipelines.ProposalRateLimit
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, ExecutionContext, Future}

/** HEL-1012 R3: every write path refuses an out-of-range or mistyped `rowCap` / `maxResponseBytes` with a `400` naming the field, before it
 *  touches a repository or a remote host (the service is built over null repositories: a path that skipped validation would reach one and
 *  fail differently). One test per path; the paths the design enumerates that need a database or a model client are covered by the payload
 *  validators these tests share. */
class RowCapWritePathsSpec extends AnyWordSpec with Matchers {

  private implicit val ec: ExecutionContext = ExecutionContext.global
  private val service = new SourceService(dataSourceRepo = null, connector = null, connectorRepo = new ConnectorRepository(null, null))
  private val user    = AuthenticatedUser(UserId("00000000-0000-0000-0000-000000000001"))

  private val badCaps: Seq[JsValue] = Seq(JsNumber(0), JsNumber(25001), JsString("2000"), JsNumber(2000.5))
  private val badBytes: Seq[JsValue] = Seq(JsNumber(0), JsNumber(SourceReadLimits.MaxResponseBytesCeiling + 1), JsString("8"))

  private def await[A](f: Future[A]): A = Await.result(f, 10.seconds)
  private def restId(extra: RestApiConfigPayload => RestApiConfigPayload) = extra(RestApiConfigPayload(connectorId = Some("c1")))
  private def restUrl(extra: RestApiConfigPayload => RestApiConfigPayload) = extra(RestApiConfigPayload(url = Some("http://localhost:1/x")))
  private val sql = SqlSourceConfigPayload("postgres", "h", 5432, "d", "u", "p", "select 1")

  private def badRequest(r: Either[ServiceError, _], field: String): Unit = {
    r shouldBe a[Left[_, _]]
    r.left.toOption.get shouldBe a[ServiceError.BadRequest]
    r.left.toOption.get.message should include(field)
  }

  "REST source create (SourceService.validateRestCreate)" should {
    "refuse a bad rowCap or maxResponseBytes on a connectorId config and on a bare url config" in {
      for (mk <- Seq[(RestApiConfigPayload => RestApiConfigPayload) => RestApiConfigPayload](restId, restUrl)) {
        badCaps.foreach(v => badRequest(await(service.validateRestCreate(CreateSourceRequest("n", DataSourceKind.RestApi, mk(_.copy(rowCap = Some(v))), None), user)), "rowCap"))
        badBytes.foreach(v => badRequest(await(service.validateRestCreate(CreateSourceRequest("n", DataSourceKind.RestApi, mk(_.copy(maxResponseBytes = Some(v))), None), user)), "maxResponseBytes"))
      }
    }
  }

  "SQL source create, infer and test" should {
    "refuse a bad rowCap on create (validateSqlCreate), infer and test" in {
      badCaps.foreach { v =>
        badRequest(service.validateSqlCreate(SqlCreateSourceRequest("n", DataSourceKind.Sql, sql.copy(rowCap = Some(v)))), "rowCap")
        badRequest(await(service.inferSql(SqlInferRequest(DataSourceKind.Sql, sql.copy(rowCap = Some(v))))), "rowCap")
        badRequest(await(service.testSql(SqlInferRequest(DataSourceKind.Sql, sql.copy(rowCap = Some(v))))), "rowCap")
      }
    }
  }

  "REST infer and test" should {
    "refuse a bad limit on a connectorId config and on a bare url config" in {
      for (mk <- Seq[(RestApiConfigPayload => RestApiConfigPayload) => RestApiConfigPayload](restId, restUrl)) {
        badCaps.foreach { v =>
          badRequest(await(service.inferRest(mk(_.copy(rowCap = Some(v))), user)), "rowCap")
          badRequest(await(service.testRest(mk(_.copy(rowCap = Some(v))), user)), "rowCap")
        }
        badBytes.foreach { v =>
          badRequest(await(service.inferRest(mk(_.copy(maxResponseBytes = Some(v))), user)), "maxResponseBytes")
          badRequest(await(service.testRest(mk(_.copy(maxResponseBytes = Some(v))), user)), "maxResponseBytes")
        }
      }
    }
  }

  "a proposal's inline REST root" should {
    "refuse a bad limit, addressed like a bad rateLimit" in {
      badCaps.foreach { v =>
        val problem = ProposalRateLimit.problem(ProposalRestApiConfig(connectorId = Some("c1"), rowCap = Some(v)), "roots[0]")
        problem.map(_.message).getOrElse("") should (include("roots[0].config") and include("rowCap"))
      }
      badBytes.foreach { v =>
        ProposalRateLimit.problem(ProposalRestApiConfig(connectorId = Some("c1"), maxResponseBytes = Some(v)), "roots[0]").map(_.message).getOrElse("") should include("maxResponseBytes")
      }
    }
  }
}
