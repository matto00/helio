package com.helio.api.routes.pipelines

import com.helio.domain.{RenameConfig}
import com.helio.domain.connectors.{ClaimBudget, RowsHold, SchemaUnits, SourceRowsPool}
import com.helio.domain.engine.SourceReadLimits
import com.helio.domain.steps.LimitConfig
import com.helio.testsupport.RecordingRowsPool
import org.apache.pekko.http.scaladsl.model.{HttpRequest, StatusCode, StatusCodes}
import org.apache.pekko.stream.scaladsl.Sink
import org.scalatest.concurrent.Eventually
import org.scalatest.time.{Millis, Seconds, Span}

import java.util.concurrent.Executors
import scala.concurrent.duration._
import scala.concurrent.{Await, ExecutionContext, Future}

/** HEL-2239 task 3.1, the analysis paths left open by the analysis specs: concise analyze and expression validation claim for their step from the shared
 *  rows pool (they have no unit of their own), and a client that goes away from a streamed analysis body gives the request's claim back. */
class WideSchemaStepClaimSpec extends PipelineApplyProposalSpecBase with WideSchemaReadFixture with Eventually {

  override protected val userId = "00000000-0000-0000-0000-00000000239b"

  private val pool = new RecordingRowsPool(16L * 1024L * 1024L)

  override protected def schemaUnits: SchemaUnits = pool.units()

  override implicit val patienceConfig: PatienceConfig = PatienceConfig(Span(30, Seconds), Span(100, Millis))

  private val Columns = 25000

  private var wide   = ""
  private var narrow = ""

  override def beforeAll(): Unit = {
    super.beforeAll()
    val chain: Vector[(String, Any)] = Vector("limit" -> LimitConfig(10), "rename" -> RenameConfig(Map("sleeper_f0000001" -> "renamed_1")))
    wide = seedChain(userId, "step-wide-pipe", seedStoredSchemaSource("step-wide", Columns), chain)._1
    narrow = seedChain(userId, "step-narrow-pipe", seedStoredSchemaSource("step-narrow", 10), chain)._1
  }

  private def concise(pipeline: String): HttpRequest = Get(s"/api/pipelines/$pipeline/analyze?concise=true").addHeader(sessionCookie).addHeader(csrfHeader)
  private def validate(pipeline: String): HttpRequest =
    Post(s"/api/pipelines/$pipeline/validate-expression", json("""{"expression":"1"}""")).addHeader(sessionCookie).addHeader(csrfHeader)

  private def answered(request: HttpRequest): (StatusCode, String) = request ~> routes ~> check((status, responseAs[String]))

  private def onFullSharedPool[A](f: => A): A = {
    val full = new RowsHold(SourceRowsPool.shared, ClaimBudget.perClaim(Duration.Zero))
    await(full.claim(SourceRowsPool.shared.capacity)) shouldBe true
    try f
    finally full.close()
  }

  private val analyses: Seq[(String, String => HttpRequest)] = Seq("concise analyze" -> (concise _), "expression validation" -> (validate _))

  // A var, not a lazy val: the sending threads read this spec's lazy members, which would deadlock with an initialiser waiting for them.
  private var sentTogether = Option.empty[Map[String, (StatusCode, String)]]

  /** Each analysis's answer over the wide source with the shared pool full. Both wait out the claim budget, so they are sent together against
   *  one full pool, each on a thread of its own, by whichever test asks first. */
  private def answersOnFullPool: Map[String, (StatusCode, String)] = sentTogether.getOrElse {
    val threads = Executors.newFixedThreadPool(analyses.size)
    val answers =
      try onFullSharedPool {
        val sent = analyses.map { case (label, request) => label -> Future(answered(request(wide)))(ExecutionContext.fromExecutor(threads)) }
        sent.map { case (label, answer) => label -> Await.result(answer, 60.seconds) }.toMap
      } finally threads.shutdown()
    sentTogether = Some(answers)
    answers
  }

  analyses.foreach { case (label, request) =>
    s"$label" should {
      "be refused busy over a wide source while the shared pool is full, and answer once it has room" in {
        val (busy, refusal) = answersOnFullPool(label)
        withClue(refusal.take(300))(busy shouldBe StatusCodes.ServiceUnavailable)
        refusal should include(SourceReadLimits.SourceRowsBusyMessage)
        val (status, body) = answered(request(wide))
        withClue(body.take(300))(status shouldBe StatusCodes.OK)
        SourceRowsPool.shared.inUse shouldBe 0L
      }

      "answer over an ordinary source while the shared pool is full" in {
        onFullSharedPool {
          val (status, body) = answered(request(narrow))
          withClue(body.take(300))(status shouldBe StatusCodes.OK)
        }
      }
    }
  }

  "a client that goes away from a streamed analysis body" should {
    "give the request's claim back" in {
      Get(s"/api/pipelines/$wide/analyze").addHeader(sessionCookie).addHeader(csrfHeader) ~> routes ~> check {
        status shouldBe StatusCodes.OK
        pool.inUse should be > 0L
        await(response.entity.dataBytes.take(1).runWith(Sink.ignore))
      }
      eventually(pool.inUse shouldBe 0L)
    }
  }
}
