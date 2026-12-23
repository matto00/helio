package com.helio.api.routes.pipelines

import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.audit.AuditEventRepository
import com.helio.testsupport.{DraftSaveApiFixture, DraftSaveSeed, RequestCpu, SameHashNames}
import org.apache.pekko.http.scaladsl.model.StatusCodes
import spray.json._

import scala.concurrent.ExecutionContext

/** HEL-2221: `POST /api/pipelines/:id/draft/save` refuses (400, the plain `ErrorResponse`, no name quoted) a draft whose ids and client ids include more than 8
 *  names sharing one hash code, counting each name as sent AND trimmed (the planner keys most of them by the trimmed form), and writes nothing. */
class DraftSaveSameHashSpec extends DraftSaveApiFixture {

  override protected def auditEventRepoFor(ctx: DbContext)(implicit ec: ExecutionContext): AuditEventRepository =
    new AuditEventRepository(ctx)

  private val names9 = SameHashNames.sameHash(9)

  private def draftWith(seed: DraftSaveSeed,clientIds: Seq[String]): (JsObject, Vector[String]) = {
    val (fingerprint, definition) = read(seed)
    val steps = stepsOf(draftOf(fingerprint, definition)) ++ clientIds.map(id => newStep(id, Left(seed.t4)))
    (withSteps(draftOf(fingerprint, definition), steps), storedState(seed))
  }

  private def refused(seed: DraftSaveSeed,clientIds: Seq[String]): Unit = {
    val (draft, before) = draftWith(seed, clientIds)
    val journals        = journalCount(userA)
    val (code, body)    = save(seed, userA, draft)
    withClue(body.compactPrint)(code shouldBe StatusCodes.BadRequest)
    val text = body.compactPrint
    text should include("hash code")
    names9.foreach(n => text should not include n)
    storedState(seed) shouldBe before
    journalCount(userA) shouldBe journals
  }

  "POST /api/pipelines/:id/draft/save" should {
    "refuse nine same-hash client ids with 400 and write nothing" in {
      refused(seedPipeline(), names9)
    }

    "not refuse eight same-hash client ids for their hash codes" in {
      val seed         = seedPipeline()
      val (draft, _)   = draftWith(seed, names9.take(8))
      val (_, body)    = save(seed, userA, draft)
      body.compactPrint should not include "hash code"
    }

    "refuse nine client ids that share a hash code only once trimmed" in {
      // Each name carries a different run of leading spaces, so the names as sent hash apart; the planner keys them by their trimmed form.
      refused(seedPipeline(), names9.zipWithIndex.map { case (n, i) => (" " * (i + 1)) + n })
    }

    "refuse 16,000 same-hash client ids in a fraction of the CPU a hashed map of them costs" in {
      val seed = seedPipeline()
      val (draft, _) = draftWith(seed, Vector.empty)
      val ids        = SameHashNames.sameHash(RequestCpu.Probe)
      val body       = JsObject(draft.fields + ("steps" -> JsArray(stepsOf(draft) ++ ids.map(id => newStep(id, Left(seed.t4))))))
      def refusedAtProbeSize(): Unit = {
        val (code, response) = save(seed, userA, body)
        code shouldBe StatusCodes.BadRequest
        response.compactPrint should include("hash code")
      }
      refusedAtProbeSize() // warm-up at the probe's size (idempotent: a refusal writes nothing), so JIT and class loading stay out of the figures
      RequestCpu.belowHashedMap("draft save, 16,000 same-hash client ids", ids)(refusedAtProbeSize())
    }
  }
}
