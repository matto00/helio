package com.helio.api

import com.helio.domain.model.{AuthenticatedUser, PipelineId, PipelineRunId, UserId}
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.pipelines.{PipelineRunGuardRepository, PipelineRunRepository}
import com.helio.services.pipelines.PipelineRunGuardConfig
import com.helio.services.ratelimit.RateLimitConfig
import com.helio.testsupport.{CorsExposeAssertions, DraftSaveApiFixture, DraftSaveSeed}
import org.apache.pekko.http.scaladsl.model.{HttpMethods, StatusCodes}
import slick.jdbc.PostgresProfile.api._

import java.time.Instant
import java.util.UUID
import scala.concurrent.{ExecutionContext, Future}

/** HEL-1990 rows 7 and 8: the DB-backed pipeline-run guard (HEL-505) answers its rate-window and concurrency-cap `429`s with a
 *  `Retry-After` a cross-origin browser can read. A REAL `PipelineRunGuardRepository` and `PipelineRunRepository` are wired into the
 *  assembled `ApiRoutes` (without them the guard is skipped entirely), and every request carries an allowed `Origin`. */
class ApiRoutesCorsExposeRunGuardSpec extends DraftSaveApiFixture with CorsExposeAssertions {

  private var runRepo: PipelineRunRepository = _

  // HEL-1993: the guard buckets `now` into epoch-aligned 60 s windows, so a loop reading the real clock can straddle a minute
  // boundary (two windows each admit the budget, the 429 arrives late). Every guard call is pinned mid-window instead; the real SQL,
  // `bucketStart` and `Retry-After` arithmetic still run, only the instant the production executor passes in is replaced.
  private class PinnedWindowGuardRepo(ctx: DbContext)(implicit ec: ExecutionContext) extends PipelineRunGuardRepository(ctx) {
    override def incrementRateIfUnderLimit(userId: UserId, limit: Int, windowSeconds: Int, now: Instant): Future[Either[Long, Unit]] =
      super.incrementRateIfUnderLimit(userId, limit, windowSeconds, PinnedWindowGuardRepo.PinnedNow)
  }
  private object PinnedWindowGuardRepo { val PinnedNow: Instant = Instant.parse("2026-01-01T00:30:30Z") } // 30 s into a window: Retry-After 30
  override protected def pipelineRunGuardRepoFor(ctx: DbContext)(implicit ec: ExecutionContext): PipelineRunGuardRepository = new PinnedWindowGuardRepo(ctx)
  override protected def pipelineRunRepoFor(ctx: DbContext)(implicit ec: ExecutionContext): PipelineRunRepository = {
    runRepo = new PipelineRunRepository(ctx); runRepo
  }
  // Pinned (not `fromEnv()`): an exported RATE_LIMIT_REQUESTS_PER_WINDOW of 3 or less would make the general `/api` limiter refuse
  // the 4th request before the run guard this spec measures (same reason as `CorsExposeApiBase.newRoutes`).
  override protected def rateLimitConfig: RateLimitConfig = RateLimitConfig(120, 60)
  override protected def pipelineRunGuardConfig: PipelineRunGuardConfig =
    PipelineRunGuardConfig(rateLimitPerWindow = 3, rateWindowSeconds = 60, maxConcurrent = 2, concurrencyRetryAfterSeconds = 15, sourceFetchRateLimitPerWindow = 100)

  private def seedFor(owner: String): DraftSaveSeed = {
    val seed = DraftSaveSeed.fresh(owner, userC)
    await(superDb.run(DBIO.seq(seed.statements.map(s => sqlu"#$s"): _*).transactionally))
    seed
  }

  "the pipeline-run guard rate window (row 7)" should {
    "answer a 429 whose Retry-After a cross-origin caller can read, at exactly its budget + 1 (dry runs count, admit no row)" in {
      val seed = seedFor(userA)
      var sent = 0
      var refused = false
      while (!refused && sent < 8) {
        sent += 1
        withOrigin(req(HttpMethods.POST, s"/api/pipelines/${seed.pipeline}/run?dry=true", userA)) ~> routes ~> check {
          if (status == StatusCodes.TooManyRequests) {
            refused = true
            assertReadableRefusal(response, StatusCodes.TooManyRequests, responseAs[String], Some("Pipeline-run rate limit exceeded"))
          }
        }
      }
      sent shouldBe 4
    }
  }

  "the pipeline-run guard concurrency cap (row 8)" should {
    "answer a 429 whose Retry-After a cross-origin caller can read once the owner has maxConcurrent non-terminal runs" in {
      val seed = seedFor(userB)
      // Seeded through the repository's own admission path (the one a real run takes), up to the cap of 2: each is a queued run.
      (1 to 2).foreach { _ =>
        await(runRepo.insertRunIfUnderConcurrencyCap(
          PipelineRunId(UUID.randomUUID().toString), PipelineId(seed.pipeline), Instant.now(), AuthenticatedUser(UserId(userB)), "manual", None, 2
        )) shouldBe PipelineRunRepository.ConcurrencyCapResult.Inserted
      }
      withOrigin(req(HttpMethods.POST, s"/api/pipelines/${seed.pipeline}/run", userB)) ~> routes ~> check {
        assertReadableRefusal(response, StatusCodes.TooManyRequests, responseAs[String], Some("Pipeline-run concurrency limit exceeded"))
      }
    }
  }
}
