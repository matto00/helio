package com.helio.domain.connectors

import com.helio.domain.engine.SourceReadLimits
import com.helio.services.sources.formats.ObjectFormatLimits.Caps
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.time.Instant
import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.{Await, Future}
import scala.concurrent.duration._

/** HEL-587 D6: the union's size and time refusals read for one newest object: none of them advises matching fewer objects, and each stays a read
 *  limit. */
class NewestObjectMessageSpec extends AnyWordSpec with Matchers {

  // One row whose nested object is one column to the format parser and three once flattened, so a cell cap of 2 is the union's to refuse.
  private val body = """[{"a":{"x":1,"y":2,"z":3}}]""".getBytes("UTF-8")

  private def bucket = new FakeBucket(
    FakeBucket.pages(Seq(FakeBucket.ref("p/a.json", body.length.toLong, written = Some(Instant.parse("2026-01-01T00:00:00Z"))))),
    _ => Future.successful(Right(body))
  )

  private def refusal(limits: UnionLimits): String =
    Await.result(
      ObjectUnionRead.read(bucket, "b", ObjectMatcher(ObjectMatch.Prefix, ""), ObjectRefreshMode.Newest, None, _ => true, "refused", limits, null),
      30.seconds
    ).left.toOption.getOrElse(fail("expected a refusal"))

  private def check(err: String, start: String): Unit = {
    err should startWith(start)
    err should not include "objects"
    SourceReadLimits.isLimitError(err) shouldBe true
  }

  "a newest read over a size limit" should {
    "say the newest object's rows are over the budget" in {
      check(refusal(FakeBucket.limits(budgetBytes = 1L)), "The newest object's rows are larger than the ")
    }

    "say the newest object's rows and columns are over the cell limit" in {
      check(refusal(FakeBucket.limits(caps = Caps.Default.copy(maxCells = 2L))), "The newest object's rows and columns come to more than 2 cells")
    }
  }
}

/** The timeout of a newest read does not advise matching fewer objects either. */
class NewestObjectTimeoutSpec extends AnyWordSpec with Matchers with S3MultiObjectHarness {

  override protected def driverTimeout: FiniteDuration = 1.millisecond

  "a newest read that does not finish in time" should {
    "advise a narrower prefix or a smaller file" in {
      serve(Seq(FakeObject("p/a.csv", "id\n1\n")), 1000, _ => None, None)
      val err = fetch("p/", Some("prefix"), refreshMode = Some("newest")).left.toOption.getOrElse(fail("expected a timeout"))
      err should endWith("; use a narrower prefix or pattern, or a smaller file")
      SourceReadLimits.isLimitError(err) shouldBe true
    }
  }
}
