package com.helio.api

import com.helio.api.http.{AuthDirectives, SessionCookies}
import com.helio.domain.connectors.LargeReadGate
import com.helio.domain.model.AuthenticatedUser
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.auth.{ResourcePermissionRepository, UserPreferenceRepository, UserRepository, UserSessionRepository}
import com.helio.infrastructure.persistence.dashboards.DashboardRepository
import com.helio.infrastructure.persistence.panels.PanelRepository
import com.helio.infrastructure.persistence.pipelines.{PipelineRepository, PipelineStepRepository}
import com.helio.infrastructure.storage.LocalFileSystem
import com.helio.spark.{PipelineRunCache, SparkJobSubmitter}
import com.helio.testsupport.{CorsExposeAssertions, PagingRunHarness}
import org.apache.pekko.http.scaladsl.model.headers.{Cookie, RawHeader}
import org.apache.pekko.http.scaladsl.model.{HttpMethods, HttpRequest, StatusCodes}
import org.apache.pekko.http.scaladsl.server.Route
import org.apache.pekko.stream.Materializer
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.nio.file.Paths
import scala.concurrent.{Future, Promise}
import scala.concurrent.duration.DurationInt

/** HEL-1990 row 9: the HEL-1964 source-read busy refusal (`503` + `Retry-After: 10`) is readable by a cross-origin browser. Unlike
 *  `SourceReadLimitRunRouteSpec` (a bare `PipelineRunSubmitRoutes`), this drives the ASSEMBLED `ApiRoutes(...).routes` tree with an
 *  allowed `Origin`: the `connector` seam is a real `RestApiConnectorDriver` whose only large-read permit the test holds, and the
 *  route used is `POST /api/pipelines/:id/run` over a REST source whose `maxResponseBytes` is above the default. */
class ApiRoutesCorsExposeSourceBusySpec extends AnyWordSpec with Matchers with PagingRunHarness with CorsExposeAssertions {

  private val gate = new LargeReadGate(permits = 1, acquireTimeout = 300.millis)
  override protected def largeReadGate: LargeReadGate = gate

  private val tenMiB = 10L * 1024L * 1024L
  extraBodies.put("/rows10", _ => objs(1 to 10))

  private val token = "tok-busy"
  private val sessions: UserSessionRepository = new UserSessionRepository {
    override def findValidSession(t: String): Future[Option[AuthenticatedUser]] = Future.successful(if (t == token) Some(dummyUser) else None)
  }

  private lazy val routes: Route = {
    val ctx = new DbContext(db, db)
    val pipelineRepo = new PipelineRepository(ctx, dataSourceRepo)
    new ApiRoutes(
      new DashboardRepository(ctx), new PanelRepository(ctx), dataSourceRepo, new ResourcePermissionRepository(ctx), new LocalFileSystem(Paths.get("/")),
      driver, new UserRepository(db), sessions, new UserPreferenceRepository(db), pipelineRepo, new PipelineStepRepository(ctx),
      new PipelineRunCache(), new SparkJobSubmitter("local", dataSourceRepo, pipelineRepo),
      dbContext = ctx
    ).routes
  }

  "POST /api/pipelines/:id/run through the assembled route tree (row 9)" should {
    "answer a 503 whose Retry-After a cross-origin caller can read while the only large-read permit is held" in {
      implicit val mat: Materializer = Materializer(typedSystem)
      val (pid, _) = seedWith("/rows10", None, None, s""","maxResponseBytes":$tenMiB""")
      val held     = Promise[Either[String, Unit]]()
      val gated    = gate.withPermit(tenMiB, 8L * 1024L * 1024L)(held.future)
      try {
        val request = withOrigin(HttpRequest(HttpMethods.POST, s"/api/pipelines/${pid.value}/run"))
          .addHeader(Cookie(SessionCookies.Name -> token))
          .addHeader(RawHeader(AuthDirectives.CsrfHeaderName, AuthDirectives.CsrfHeaderValue))
        val response = await(Route.toFunction(routes)(typedSystem.classicSystem)(request))
        val body     = await(response.entity.toStrict(10.seconds)).data.utf8String
        assertReadableRefusal(response, StatusCodes.ServiceUnavailable, body, Some(s"""Source "paged-rows10": ${LargeReadGate.BusyMessage}"""))
      } finally { held.success(Right(())); await(gated) }
    }
  }
}
