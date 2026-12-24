package com.helio.api.routes.firstrun

import com.helio.domain.connectors.{ClaimBudget, RowsHold, SourceRowsPool}
import com.helio.infrastructure.persistence.sources.DataSourceRepository.SchemaParseCounters
import org.apache.pekko.http.scaladsl.model.{ContentTypes, HttpEntity, StatusCodes}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.util.concurrent.atomic.AtomicLong
import scala.concurrent.Await
import scala.concurrent.duration._

/** HEL-2238 task 2.5: `POST /api/first-run/template` creates the persona's CSV source, then applies a proposal with Outputs over it as an EXISTING root, so it does
 *  read that root's stored list. HEL-2239 D3: a persona CSV is a few columns, so the list is of ordinary size and takes no claim; the click succeeds while the
 *  shared pool is held almost full (all but 512 KiB). Before HEL-2239 that pool refused it busy. */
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

  "POST /api/first-run/template" should {
    "build the dashboard on a pool without room, reading the stored list projected and taking no claim for it" in {
      val held   = pool.capacity - pool.inUse - 512L * 1024L
      val filler = new RowsHold(pool, ClaimBudget.perClaim(60.seconds))
      require(Await.result(filler.claim(held), 5.seconds), "the filler could not take the shared pool")
      val before = projectedReads.get
      try {
        template() ~> routes ~> check {
          withClue(responseAs[String])(status shouldBe StatusCodes.Created)
        }
      } finally filler.close()
      projectedReads.get - before should be >= 1L
    }
  }
}
