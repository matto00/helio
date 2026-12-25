package com.helio.domain.connectors

import com.helio.services.sources.formats.ObjectFormatLimits.Caps
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.util.concurrent.ConcurrentLinkedQueue
import scala.concurrent.duration._
import scala.concurrent.{Await, ExecutionContext, Future}
import scala.jdk.CollectionConverters._

/** HEL-564 D2: the vendor-neutral reader (the seam S3 will reuse), driven by a fake client so the ORDER of its steps is what is asserted:
 *  format first, then open, stat, the size refusal, the permit, the bounded read, the parse. */
class ObjectStorageReadSpec extends AnyWordSpec with Matchers {

  private implicit val ec: ExecutionContext = ExecutionContext.global
  private val loc = ObjectLocation("b", "k.csv")

  private final class Fake(size: String, bytes: Array[Byte]) extends ObjectStoreClient {
    val calls = new ConcurrentLinkedQueue[String]()
    def log: List[String] = calls.asScala.toList
    override def openBucket(bucket: String): Future[Either[String, ObjectBucketSession]] = Future.successful(Left("not used"))
    override def open(l: ObjectLocation): Future[Either[String, ObjectStoreSession]] = {
      calls.add("open")
      Future.successful(Right(new ObjectStoreSession {
        override def stat(): Future[Either[String, ObjectStat]] = {
          calls.add("stat")
          Future.successful(size.toLongOption.filter(_ >= 0).map(s => ObjectStat(s, "v1")).toRight(ObjectStorageRead.BadSizeMessage))
        }
        override def read(s: ObjectStat, maxBytes: Long): Future[Either[String, Array[Byte]]] = {
          calls.add(s"read:${s.version}:$maxBytes")
          Future.successful(Right(bytes))
        }
      }))
    }
  }

  private def run(c: Fake, key: String = "k.csv", caps: Caps = Caps.Default, format: Option[String] = None) =
    Await.result(
      ObjectStorageRead.read(c, ObjectLocation("b", key), format, caps, new LargeReadGate(), 8L * 1024 * 1024, () => false, "timed out"),
      30.seconds
    )

  "the shared reader" should {
    "resolve the format before opening anything" in {
      val c = new Fake("4", "a\n1\n".getBytes)
      run(c, key = "noext").isLeft shouldBe true
      c.log shouldBe empty
    }

    "stat, then read exactly the statted version bounded at the cap, then parse" in {
      val c = new Fake("4", "a\n1\n".getBytes)
      run(c).toOption.get.size shouldBe 1
      c.log shouldBe List("open", "stat", s"read:v1:${Caps.Default.maxBytes}")
    }

    "refuse an over-cap size without reading" in {
      val c = new Fake("2000", Array.emptyByteArray)
      run(c, caps = Caps.Default.copy(maxBytes = 1000L)).isLeft shouldBe true
      c.log shouldBe List("open", "stat")
    }

    "refuse a size that is not a number without reading" in {
      val c = new Fake("many", Array.emptyByteArray)
      run(c) shouldBe Left(ObjectStorageRead.BadSizeMessage)
      c.log shouldBe List("open", "stat")
    }

    "check a connection with open and stat only" in {
      val c = new Fake("4", Array.emptyByteArray)
      Await.result(ObjectStorageRead.check(c, loc), 10.seconds) shouldBe Right(())
      c.log shouldBe List("open", "stat")
    }
  }
}
