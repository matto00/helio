package com.helio.services.sources

import com.helio.api.routes.sources.SourcePreviewRoutes
import com.helio.domain.connectors.{ClaimBudget, SqlRowsClaim}
import com.helio.domain.engine.SourceReadLimits
import org.apache.pekko.http.scaladsl.Http
import org.apache.pekko.http.scaladsl.model.{HttpMethods, HttpRequest, StatusCodes}
import org.apache.pekko.http.scaladsl.unmarshalling.Unmarshal
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import scala.concurrent.Await
import scala.concurrent.duration._

/** HEL-2000 task 1.4 (real bound): `POST /sources/:id/refresh` of a SQL source through a REAL bound HTTP server over [[SourcePreviewRoutes]] and a
 *  `SourceService` built with the seam (`ApiRoutes` does not thread it), the pool held full at the REAL request budget (10 s, `ClaimBudget.request()`):
 *  the client gets the 503 with `Retry-After` before 20 s (Pekko's request timeout), and the read never connected (C1: the host-resolve count is 0). */
class SqlDirectClaimBoundSpec extends AnyWordSpec with Matchers with SqlDirectClaimFixture {

  private def system = claimSystem.classicSystem

  "A SQL refresh through a bound server with the pool full at the real 10 s budget" should {
    "answer 503 with Retry-After and the busy message before the 20 s request timeout, without connecting" in {
      val user    = newUser(); val id = seedSql(user)
      val full    = new FullPool
      val claim   = SqlRowsClaim(full.pool, () => ClaimBudget.request())
      val s       = stack(claim)
      val binding = Await.result(Http(system).newServerAt("localhost", 0).bind(new SourcePreviewRoutes(s.sourceService, user).routes), 10.seconds)
      try {
        val t0       = System.nanoTime()
        val response = Await.result(Http(system).singleRequest(HttpRequest(HttpMethods.POST, s"http://localhost:${binding.localAddress.getPort}/sources/${id.value}/refresh")), 25.seconds)
        val ms       = (System.nanoTime() - t0) / 1e6
        val body     = Await.result(Unmarshal(response.entity).to[String], 5.seconds)
        response.status shouldBe StatusCodes.ServiceUnavailable
        response.headers.find(_.lowercaseName == "retry-after").map(_.value) shouldBe Some(SourceReadLimits.BusyRetryAfterSeconds.toString)
        body should include(BusyMessage)
        ms should be >= 9000.0 // it really waited the budget, so the claim is what refused it
        ms should be < 20000.0
        s.resolves.count.get shouldBe 0
        full.pool.inUse shouldBe 64 * KiB
        full.pool.waiting shouldBe 0
      } finally {
        Await.ready(binding.unbind(), 10.seconds)
        full.release()
      }
      full.pool.inUse shouldBe 0L
    }
  }
}
