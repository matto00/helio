package com.helio.api.routes.firstrun

import com.helio.domain.connectors.{ClaimBudget, RowsHold, SourceRowsPool}
import com.helio.domain.engine.SourceReadLimits
import com.helio.infrastructure.persistence.sources.DataSourceRepository.SchemaParseCounters
import org.apache.pekko.http.scaladsl.model.{ContentTypes, HttpEntity, StatusCodes}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._

import java.util.concurrent.atomic.AtomicLong
import scala.concurrent.Await
import scala.concurrent.duration._

/** HEL-2238 task 2.5: `POST /api/first-run/template` creates the persona's CSV source, then applies a proposal with Outputs over it as an EXISTING root, so it does
 *  read that root's stored list, charged. Its unit stays closed (no REST inference), so the claim comes from the shared pool (`SqlRowsClaim.default`), which this
 *  spec holds almost full for one request (all but 512 KiB, so a claim of a CSV's list, whose floor is 1 MiB, finds no room while any small claim of another suite
 *  still fits). Busy answers the 503 every read-limit refusal answers, the source the click created is deleted again and the pool is restored. A too-wide refusal
 *  is unreachable here by construction: a persona CSV is a few columns, nowhere near the pool, so no example claims one. */
class FirstRunStoredRootReadsSpec extends AnyWordSpec with Matchers with FirstRunRoutesFixture {

  private val projectedReads = new AtomicLong(0L)
  private val pool           = SourceRowsPool.shared

  override def beforeAll(): Unit = {
    super.beforeAll()
    SchemaParseCounters.projectedReadHook = (_, owner) => if (owner == userId) { projectedReads.incrementAndGet(); () }
  }

  override def afterAll(): Unit = {
    SchemaParseCounters.projectedReadHook = (_, _) => ()
    super.afterAll()
  }

  private def template() = authed(Post("/api/first-run/template", HttpEntity(ContentTypes.`application/json`, """{"template":"ops"}""")))
  private def owned(table: String): Int = sql1(sql"SELECT count(*)::int FROM #$table WHERE owner_id = $userId::uuid".as[Int].head)

  "POST /api/first-run/template" should {
    "be refused busy when the pool has no room for the stored-list read, deleting the source it created and restoring the pool" in {
      val sources   = owned("data_sources")
      val pipelines = owned("pipelines")
      val held      = pool.capacity - pool.inUse - 512L * 1024L
      val filler    = new RowsHold(pool, ClaimBudget.perClaim(60.seconds))
      require(Await.result(filler.claim(held), 5.seconds), "the filler could not take the shared pool")
      try {
        template() ~> routes ~> check {
          withClue(responseAs[String])(status shouldBe StatusCodes.ServiceUnavailable)
          responseAs[String] should include(SourceReadLimits.SourceRowsBusyMessage)
        }
      } finally filler.close()
      owned("data_sources") shouldBe sources
      owned("pipelines") shouldBe pipelines
    }

    "build the dashboard on a pool with room, reading the stored list once projected under its claim" in {
      val before = projectedReads.get
      template() ~> routes ~> check {
        withClue(responseAs[String])(status shouldBe StatusCodes.Created)
      }
      projectedReads.get - before should be >= 1L
    }
  }
}
