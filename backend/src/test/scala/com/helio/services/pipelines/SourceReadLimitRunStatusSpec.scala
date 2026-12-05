package com.helio.services.pipelines

import com.helio.domain.connectors.LargeReadGate
import com.helio.domain.engine.SourceReadLimits
import com.helio.domain.model.{OutputId, PipelineId}
import com.helio.services.ServiceError
import com.helio.testsupport.PagingRunHarness
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._
import spray.json.DefaultJsonProtocol._

import java.util.UUID
import scala.concurrent.duration.DurationInt
import scala.concurrent.Promise

/** HEL-1964: every run path (real run, dry run, step preview, Output preview) over a REST source refused by a read limit answers the one status of
 *  its refusal class with the curated message in full: 422 for a body over `maxResponseBytes` and for `maxRequests`, 503 with a retry-after for
 *  the busy gate. Real services over embedded Postgres and a local stub, the real driver. Each case uses a refusal whose message or status this
 *  change introduced (the bare "Request failed" and "Pipeline execution failed" were its predecessors). */
class SourceReadLimitRunStatusSpec extends AnyWordSpec with Matchers with PagingRunHarness {

  private val gate = new LargeReadGate(permits = 1, acquireTimeout = 300.millis)
  override protected def largeReadGate: LargeReadGate = gate

  private val tenMiB   = 10L * 1024L * 1024L
  private val bodyMsg  = "The response body is larger than the 8388608-byte limit; raise the source's maxResponseBytes (at most 16777216) or narrow the response"
  private val maxReq   = "Pagination did not finish within maxRequests (2 requests) and the source has more pages; raise maxRequests (at most 100) or narrow the query"
  private val endless  = """{"style":"page","pageSizeParam":"size","pageSize":5,"maxRequests":2}"""

  private def wide(n: Int, width: Int): String = (1 to n).map(i => s"""{"id":$i,"pad":"${"x" * width}"}""").mkString("[", ",", "]")
  extraBodies.put("/body9mib", _ => wide(9000, 1000))
  extraBodies.put("/endless", _ => objs(1 to 5))
  extraBodies.put("/rows10", _ => objs(1 to 10))

  private def errorLog(pid: PipelineId): String = historyJson(pid).fields("errorLog").convertTo[String]

  /** The step wrapper the engine puts around a secondary source's refusal: its step id and lane path are the only variable parts. */
  private def joinPrefix(pid: PipelineId): String = {
    val step = firstStepId(pid)
    s"Pipeline execution failed at step $step (join) [path: root:${pid.value} > $step]: "
  }

  private def holding[A](body: => A): A = {
    val held   = Promise[Either[String, Unit]]()
    val gated  = gate.withPermit(tenMiB, 8L * 1024L * 1024L)(held.future)
    try body finally { held.success(Right(())); await(gated) }
  }

  "a real run" should {
    "answer 422 with the curated body-limit message, which is also its errorLog" in {
      val (pid, _) = seedWith("/body9mib", None, None, "")
      runEither(pid) shouldBe Left(ServiceError.UnprocessableEntity(s"""Source "paged-body9mib": $bodyMsg"""))
      errorLog(pid) shouldBe s"""Source "paged-body9mib": $bodyMsg"""
    }

    "answer 422 with the curated maxRequests message, which is also its errorLog" in {
      val (pid, _) = seedWith("/endless", Some(endless), None, "")
      runEither(pid) shouldBe Left(ServiceError.UnprocessableEntity(s"""Source "paged-endless": $maxReq"""))
      errorLog(pid) shouldBe s"""Source "paged-endless": $maxReq"""
    }

    "answer 503 with the retry-after while the only large-read permit is held" in {
      val (pid, _) = seedWith("/rows10", None, None, s""","maxResponseBytes":$tenMiB""")
      holding {
        val msg = s"""Source "paged-rows10": ${LargeReadGate.BusyMessage}"""
        runEither(pid) shouldBe Left(ServiceError.ServiceUnavailable(msg, SourceReadLimits.BusyRetryAfterSeconds))
      }
    }
  }

  "a dry run" should {
    "answer 422 with the curated maxRequests message" in {
      val (pid, _) = seedWith("/endless", Some(endless), None, "")
      runEither(pid, dry = true) shouldBe Left(ServiceError.UnprocessableEntity(s"""Source "paged-endless": $maxReq"""))
    }
  }

  "a step preview" should {
    "answer 422 with the curated body-limit message for the primary source" in {
      val (pid, _) = seedWith("/body9mib", None, None, "")
      await(service.previewStep(pid, firstStepId(pid), dummyUser)) shouldBe Left(ServiceError.UnprocessableEntity(s"""Source "paged-body9mib": $bodyMsg"""))
    }

    "answer 503 with the retry-after for a busy primary source" in {
      val (pid, _) = seedWith("/rows10", None, None, s""","maxResponseBytes":$tenMiB""")
      holding {
        await(service.previewStep(pid, firstStepId(pid), dummyUser)) shouldBe
          Left(ServiceError.ServiceUnavailable(s"""Source "paged-rows10": ${LargeReadGate.BusyMessage}""", SourceReadLimits.BusyRetryAfterSeconds))
      }
    }

    "answer 422 with the FULL curated maxRequests message, naming the source, for a join secondary" in {
      val (pid, _, _) = seedJoin("/rows10", """{"style":"page","pageSizeParam":"size","pageSize":50}""", "/endless", endless)
      await(service.previewStep(pid, firstStepId(pid), dummyUser)) shouldBe Left(ServiceError.UnprocessableEntity(s"""${joinPrefix(pid)}Source "paged-endless": $maxReq"""))
    }

    "answer 422 with the FULL curated body-limit message, naming the source, for a join secondary" in {
      val (pid, _, _) = seedJoin("/rows10", """{"style":"page","pageSizeParam":"size","pageSize":50}""", "/body9mib", """{"style":"page","pageSizeParam":"size","pageSize":5}""")
      await(service.previewStep(pid, firstStepId(pid), dummyUser)) shouldBe Left(ServiceError.UnprocessableEntity(s"""${joinPrefix(pid)}Source "paged-body9mib": $bodyMsg"""))
    }
  }

  "an Output preview" should {
    "answer 422 with the curated maxRequests message" in {
      import slick.jdbc.PostgresProfile.api._
      val (pid, _) = seedWith("/endless", Some(endless), None, "")
      val outId    = UUID.randomUUID().toString
      // An Output bound to the root itself (no step): the source-level preview site, beside the step-level one above.
      await(db.run(sqlu"""INSERT INTO outputs (id,pipeline_id,node_step_id,owner_id,name,kind,config,schema,position,created_at,updated_at,root_id) VALUES
        ($outId,${pid.value},NULL,'00000000-0000-0000-0000-000000000001'::uuid,'o','table','{}','[]',0,now(),now(),${pid.value})"""))
      await(service.previewOutputs(pid, Some(OutputId(outId)), dummyUser)) shouldBe Left(ServiceError.UnprocessableEntity(s"""Source "paged-endless": $maxReq"""))
      await(service.previewOutputs(pid, None, dummyUser)) shouldBe Left(ServiceError.UnprocessableEntity(s"""Source "paged-endless": $maxReq"""))
    }
  }
}
