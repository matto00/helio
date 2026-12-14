package com.helio.services.sources

import com.helio.api.protocols.pipelines.{PipelineProposal, PipelineProposalSource}
import com.helio.api.protocols.sources.{PatchDataSourceRequest, SqlCreateSourceRequest, SqlInferRequest}
import com.helio.domain.connectors.{ClaimBudget, SqlRowsClaim, WeightedReadPool}
import com.helio.domain.engine.SourceReadLimits
import com.helio.domain.model.{DataSourceKind, SqlSource}
import com.helio.services.ServiceError
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import scala.concurrent.Future
import scala.concurrent.duration._

/** HEL-2000 D6: the direct SQL reads claim from the rows pool BEFORE they connect (design D1 rows 1-7, 8 as a guard). Each case injects a small pool held
 *  FULL and a 1 s request budget into the service, calls the service entry the route calls, and asserts (a) the outcome the route keeps today (design D4),
 *  (b) it returned well under 5 s (an implementation that ignores the injected budget waits the real 10 s or reads at once), (c) NO connection was attempted:
 *  `sqlResolveHost` calls equal EXACTLY the stated validation-time count (standing constraint C1: without the claim a read against a full pool would still
 *  connect, so status and message alone cannot tell the claim apart), and (d) the read held nothing: the pool holds only the filler until it is released. */
class SqlDirectClaimRoutesSpec extends AnyWordSpec with Matchers with SqlDirectClaimFixture {

  private val Retry = SourceReadLimits.BusyRetryAfterSeconds

  /** Runs `call` against a full pool; returns its result after the shared assertions. `validation` is the exact number of host resolutions the route makes
   *  BEFORE its read starts (a connection attempt adds one on the unpooled path, two on the pooled path when no idle connection exists). */
  private def withFullPool[T](validation: Int)(call: Stack => Future[T]): T = {
    val full = new FullPool
    val s    = stack(full.claim())
    val t0   = System.nanoTime()
    val out  = try await(call(s)) finally { /* released below, after the pool assertions */ }
    val ms   = (System.nanoTime() - t0) / 1e6
    ms should be < 5000.0
    s.resolves.count.get shouldBe validation
    full.pool.inUse shouldBe 64 * KiB // only the filler: the read took nothing and holds nothing
    full.pool.waiting shouldBe 0
    full.release()
    full.pool.inUse shouldBe 0L
    out
  }

  private val busy503 = Left(ServiceError.ServiceUnavailable(BusyMessage, Retry))

  "A SQL schema refresh (row 1)" should {
    "answer 503 with Retry-After and the busy message without connecting" in {
      val user = newUser(); val id = seedSql(user)
      withFullPool(0)(_.sourceService.refresh(id, user)) shouldBe busy503
    }
  }

  "A SQL source preview (row 2)" should {
    "answer 503 with Retry-After and the busy message without connecting" in {
      val user = newUser(); val id = seedSql(user)
      withFullPool(0)(_.sourceService.preview(id, user)) shouldBe busy503
    }
  }

  "A SQL infer (row 3)" should {
    "answer 503 with Retry-After and the busy message without connecting" in {
      withFullPool(0)(_.sourceService.inferSql(SqlInferRequest("sql", sqlPayload()))) shouldBe busy503
    }
  }

  "analyze-proposal with an inline SQL root (row 4)" should {
    "answer 503 with Retry-After and the busy message without connecting" in {
      val user     = newUser()
      val root     = PipelineProposalSource(None, Some(DataSourceKind.Sql), Some("Inline"), None, None, Some(sqlPayload()), None)
      val proposal = PipelineProposal("P", Vector(root), Vector.empty)
      withFullPool(0)(_.pipelineService.analyzeProposal(proposal, user)) shouldBe busy503
    }
  }

  "POST /api/sources for a SQL source (row 5)" should {
    "save the source and carry the busy message as fetchError, connecting never (one create-time validation resolve)" in {
      val user   = newUser()
      val before = sourceCount(user)
      val result = withFullPool(1)(_.sourceService.createSql(SqlCreateSourceRequest("orders", "sql", sqlPayload()), user))
      val resp   = result.getOrElse(fail(s"expected a saved source, got $result"))
      resp.fetchError shouldBe Some(BusyMessage)
      resp.inferredSchema shouldBe None
      sourceCount(user) shouldBe before + 1
    }
  }

  "A config edit that changes the query (row 6)" should {
    "save the edit and carry the busy message as fetchError, connecting never (one validation resolve)" in {
      val user   = newUser(); val id = seedSql(user)
      val patch  = PatchDataSourceRequest(None, Some(JsObject("query" -> JsString("select 2 as b"))))
      val result = withFullPool(1)(_.sourceService.configEdit.patch(id, patch, user))
      val resp   = result.getOrElse(fail(s"expected the saved edit, got $result"))
      resp.fetchError shouldBe Some(BusyMessage)
      await(dataSourceRepo.findByIdOwned(id, user)).collect { case s: SqlSource => s.config.query } shouldBe Some("select 2 as b")
    }
  }

  "The inline-root schema dry run (row 7)" should {
    "report the busy message as the schema's fetch error without connecting (one validation resolve)" in {
      val user   = newUser()
      val result = withFullPool(1)(_.sourceService.dryRunSqlSchema(SqlCreateSourceRequest("orders", "sql", sqlPayload()), user, () => Right(())))
      result.map(_.fetchError) shouldBe Right(Some(BusyMessage))
    }
  }

  // HEL-2122: a stored query the read-only guard refuses is answered by the guard whatever the pool state, never by the busy 503.
  "A guard-refused stored query (HEL-2122)" should {
    def emptyPoolClaim = SqlRowsClaim(new WeightedReadPool(64 * KiB), () => ClaimBudget.requestDeadline(1.second))

    "answer the same on a full pool as on an empty one for refresh, never the busy 503" in {
      val user = newUser(); val id = seedSql(user, "DELETE FROM t")
      val onEmpty = await(stack(emptyPoolClaim).sourceService.refresh(id, user))
      val onFull  = withFullPool(0)(_.sourceService.refresh(id, user))
      onFull shouldBe onEmpty
      onFull should not be busy503
    }

    "answer the same on a full pool as on an empty one for preview, never the busy 503" in {
      val user = newUser(); val id = seedSql(user, "DELETE FROM t")
      val onEmpty = await(stack(emptyPoolClaim).sourceService.preview(id, user))
      val onFull  = withFullPool(0)(_.sourceService.preview(id, user))
      onFull shouldBe onEmpty
      onFull should not be busy503
    }
  }

  // GUARD (labelled): the SQL connection test runs only a SELECT 1 probe and keeps no rows (design D1 row 8), so a full pool must not touch it. Its named
  // mutation is routing `testSql` through a claim (see evidence/mutations.txt).
  "GUARD: the SQL connection test (row 8)" should {
    "answer as it does today with the pool full: it connects (one connect-time resolve), takes no claim and waits on nothing" in {
      val response = withFullPool(1)(_.sourceService.testSql(SqlInferRequest("sql", sqlPayload())))
      response.map(_.ok) shouldBe Right(true)
    }
  }
}
