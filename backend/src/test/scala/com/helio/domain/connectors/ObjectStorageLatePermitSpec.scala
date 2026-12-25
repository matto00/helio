package com.helio.domain.connectors

import com.helio.domain.engine.SourceReadLimits
import com.helio.domain.model.UserId
import com.helio.services.sources.formats.ObjectFormatLimits.Caps
import com.helio.services.sources.formats.ParquetChildProcess
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.Behaviors
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import scala.concurrent.duration._
import scala.concurrent.{Await, ExecutionContext, Future, Promise}

/** HEL-564 D6 (a), restated by HEL-568 D3a: work that CANNOT be aborted and finishes late (a client that does not return, a parse) keeps the
 *  large-read permit until it returns, whatever the caller stopped waiting for, so the shared budget is never over-granted. A network request is
 *  no such work any more: it is aborted at the deadline (`GuardedObjectFetchDeadlineSpec`). */
class ObjectStorageLatePermitSpec extends AnyWordSpec with Matchers {

  private implicit val system: ActorSystem[Nothing] = ActorSystem[Nothing](Behaviors.empty[Nothing], "late-permit-spec")
  private implicit val ec: ExecutionContext         = system.executionContext

  private val Total = 1.second

  "the large-read permit" should {
    "stay held past the deadline while a read that cannot be aborted is still running, and be free once it returns" in {
      val lateBytes = Promise[Either[String, Array[Byte]]]()
      val client = new ObjectStoreClient {
        override def open(loc: ObjectLocation): Future[Either[String, ObjectStoreSession]] = Future.successful(Right(new ObjectStoreSession {
          override def stat(): Future[Either[String, ObjectStat]]                                        = Future.successful(Right(ObjectStat(4L, "v1")))
          override def read(stat: ObjectStat, maxBytes: Long): Future[Either[String, Array[Byte]]] = lateBytes.future
        }))
        override def openBucket(bucket: String): Future[Either[String, ObjectBucketSession]] = Future.successful(Left("not used"))
      }
      val gate = new LargeReadGate(1, 100.millis)
      val core = new ObjectStorageDriverCore(
        _ => Future.successful(Some(true)), "off", "unavailable", "failed", "Test", Total,
        new WeightedReadPool(SourceReadLimits.SourceRowsPoolBytes, SourceReadLimits.SourceRowsFairnessMillis), gate, Caps.Default,
        () => ParquetChildProcess.Settings.Default, classOf[ObjectStorageLatePermitSpec]
      )
      val plan = ObjectReadPlan(ObjectLocation("bucket", "k.csv"), Some("csv"), Right(()), _ => client)
      def retake() = Await.result(gate.withPermit(Long.MaxValue, 0L)(Future.successful(Right("taken"))), 5.seconds)

      val answer = Await.result(core.fetchInUnit(plan, 10, UserId("00000000-0000-0000-0000-000000000009"), null), 5.seconds)
      answer shouldBe Left("Test read did not finish within 1 s")
      // well past the deadline: the read is still running, so the permit is still its own
      Thread.sleep(600)
      retake() shouldBe Left(LargeReadGate.BusyMessage)
      lateBytes.success(Right("a\n1\n".getBytes("UTF-8")))
      val patient = new WaitingFor(gate)
      patient.permit shouldBe Right("taken")
    }
  }

  /** Takes the permit, asking again until it is granted or five seconds pass. */
  private final class WaitingFor(gate: LargeReadGate) {
    def permit: Either[String, String] = {
      val until                        = 5.seconds.fromNow
      def take(): Either[String, String] = Await.result(gate.withPermit(Long.MaxValue, 0L)(Future.successful(Right("taken"))), 5.seconds)
      var last                         = take()
      while (last.isLeft && until.hasTimeLeft()) last = take()
      last
    }
  }
}
