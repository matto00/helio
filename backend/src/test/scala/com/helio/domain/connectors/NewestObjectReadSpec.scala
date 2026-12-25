package com.helio.domain.connectors

import com.helio.domain.engine.SourceReadLimits
import com.helio.services.sources.formats.ObjectFormatLimits.Caps
import org.apache.pekko.http.scaladsl.model.{HttpResponse, StatusCodes}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

/** HEL-587 tasks 3.1 to 3.5: `refreshMode: newest` over a fake bucket, the same expectations for Cloud Storage and S3. */
trait NewestObjectReadBehaviours extends Matchers { this: AnyWordSpec with MultiObjectHarness =>

  private val Newest        = Some("newest")
  private val Prefix        = Some("prefix")
  private val NotCertain    =
    "The bucket lists more names than one read covers (10 pages of up to 1,000), so its newest file cannot be told for certain; use a narrower prefix or pattern"
  private val NoWriteTime   = "The bucket did not give a valid write time for every matching object, so its newest file cannot be told"
  private val NoMatch       = "No object matches this prefix or pattern"
  private val NewestPrefix  = "The newest object: "

  protected def obj(key: String, day: Int, body: String = "id\n1\n"): FakeObject =
    FakeObject(key, body, written = Some(f"2026-01-$day%02dT00:00:00.000Z"))

  protected def at(key: String, written: String, body: String = "id\n1\n"): FakeObject = FakeObject(key, body, written = Some(written))

  private def serveAll(objects: FakeObject*): Unit = serve(objects, 1000, _ => None, None)

  private def newest(key: String = "p/", objectMatch: Option[String] = Prefix): Either[String, FetchOutcome] =
    fetch(key, objectMatch, refreshMode = Newest)

  private def ids(out: Either[String, FetchOutcome]): Vector[String] = out match {
    case Right(o)  => o.rows.map(_.asJsObject.fields("id").convertTo[String](DefaultJsonProtocol.StringJsonFormat))
    case Left(err) => fail(s"the read failed: $err")
  }

  private def refused(out: Either[String, _]): String = out.left.toOption.getOrElse(fail("expected a refusal"))

  "the newest rule" should {
    "take the latest write time, whatever the names' order, and request only that object" in {
      serveAll(obj("p/a.csv", 9, "id\nnew\n"), obj("p/z.csv", 2, "id\nold\n"))
      ids(newest()) shouldBe Vector("new")
      contentKeys shouldBe List("p/a.csv")
    }

    "take the later name when two times are equal" in {
      serveAll(obj("p/a.csv", 5, "id\nfirst\n"), obj("p/b.csv", 5, "id\nsecond\n"), obj("p/c.csv", 1, "id\nthird\n"))
      ids(newest()) shouldBe Vector("second")
    }

    "break a tie by UTF-8 byte order, not by a string compare" in {
      // U+10000 is after U+FF61 in UTF-8 bytes and before it in a String's UTF-16 order.
      serveAll(obj("p/｡.csv", 5, "id\nbmp\n"), obj("p/𐀀.csv", 5, "id\nsupplementary\n"), obj("p/z.csv", 5, "id\nascii\n"))
      ids(newest()) shouldBe Vector("supplementary")
    }

    "compare times as instants, a fraction included" in {
      serveAll(at("p/a.csv", "2026-01-01T00:00:00.5Z", "id\nlater\n"), at("p/b.csv", "2026-01-01T00:00:00Z", "id\nearlier\n"))
      ids(newest()) shouldBe Vector("later")
    }

    "take an old file that was uploaded again" in {
      serveAll(obj("p/2026-01-01.csv", 20, "id\nbackfill\n"), obj("p/2026-01-19.csv", 19, "id\nlatest-name\n"))
      ids(newest()) shouldBe Vector("backfill")
    }

    "never take a folder key or a zero-byte object" in {
      serveAll(obj("p/a.csv", 1, "id\ndata\n"), obj("p/sub/", 9, "x"), obj("p/_SUCCESS.csv", 9, ""))
      ids(newest()) shouldBe Vector("data")
      contentKeys shouldBe List("p/a.csv")
    }

    "pick within a pattern" in {
      serveAll(obj("p/a.csv", 1, "id\ncsv\n"), obj("p/b.log", 9, "not data"), obj("p/sub/c.csv", 9, "id\ndeep\n"))
      ids(newest("p/*.csv", Some("glob"))) shouldBe Vector("csv")
    }
  }

  "a newest read over the whole listing" should {
    "find the newest object on the tenth page" in {
      serve((1 to 10).map(i => obj(f"p/$i%02d.csv", i, s"id\n$i\n")), 1, _ => None, None)
      ids(newest()) shouldBe Vector("10")
      listRequestCount shouldBe 10
    }

    "not stop at 201 matches" in {
      serveAll((1 to 250).map(i => obj(f"p/$i%03d.csv", if (i == 250) 9 else 1, s"id\n$i\n")): _*)
      val out = newest()
      ids(out) shouldBe Vector("250")
      out.toOption.get.truncated shouldBe false
      out.toOption.get.objectsRead shouldBe None
    }

    "fail when the tenth page names an eleventh, and request no content" in {
      serve((1 to 11).map(i => obj(f"p/$i%02d.csv", i)), 1, _ => None, None)
      refused(newest()) shouldBe NotCertain
      listRequestCount shouldBe 10
      contentKeys shouldBe empty
    }

    "say so also when nothing matched so far" in {
      serve((1 to 11).map(i => obj(f"p/$i%02d.log", i)), 1, _ => None, None)
      refused(newest("p/*.csv", Some("glob"))) shouldBe NotCertain
      contentKeys shouldBe empty
    }

    "fail with a message, never zero rows, when nothing counts" in {
      serveAll(obj("p/", 1, "x"), obj("p/empty.csv", 2, ""), obj("other/a.csv", 3))
      refused(newest()) shouldBe NoMatch
    }
  }

  "a newest object that cannot be read" should {
    "be refused for an unknown extension, with no content request" in {
      serveAll(obj("p/a.csv", 1), obj("p/readme.txt", 9, "hello"))
      val err = refused(newest())
      err should startWith(NewestPrefix + "cannot tell the format")
      err should not include "readme"
      SourceReadLimits.isLimitError(err) shouldBe true
      contentKeys shouldBe empty
    }

    "be refused when it is over the size cap, with no content request" in {
      serveAll(obj("p/a.csv", 1), obj("p/b.csv", 9, "id\n" + ("x\n" * 600)))
      val err = refused(newest())
      err should startWith(NewestPrefix)
      err should include(SourceReadLimits.ObjectTooLargeMarker)
      contentKeys shouldBe empty
    }

    "fail when it does not parse, the message naming no position and no key" in {
      serveAll(obj("p/a.csv", 1), FakeObject("p/b.json", "{broken", written = Some("2026-01-09T00:00:00Z")))
      val err = refused(newest())
      err should startWith(NewestPrefix)
      err should not include "in name order"
      err should not include "b.json"
      contentKeys shouldBe List("p/b.json")
    }

    Seq(403 -> "may not read", 404 -> "changed or removed", 412 -> "changed or removed").foreach { case (code, text) =>
      s"fail on a $code after the listing and request no other object" in {
        serve(Seq(obj("p/a.csv", 1), obj("p/b.csv", 9)), 1000, o => if (o.key == "p/b.csv") Some(HttpResponse(StatusCodes.custom(code, "x"))) else None, None)
        refused(newest()) should include(text)
        contentKeys shouldBe List("p/b.csv")
      }
    }
  }

  "write times" should {
    val bad = Seq(
      "missing"           -> None,
      "not a time"        -> Some("yesterday"),
      "with an offset"    -> Some("2026-01-02T00:00:00+00:00"),
      "an impossible day" -> Some("2026-02-30T00:00:00Z"),
      "hour 24"           -> Some("2026-01-02T24:00:00Z"),
      "too long a fraction" -> Some("2026-01-02T00:00:00.0000000001Z")
    )
    bad.foreach { case (name, written) =>
      s"refuse a newest read when a counted match's time is $name, and leave a union unaffected" in {
        serveAll(obj("p/a.csv", 1), FakeObject("p/b.csv", "id\n2\n", written = written))
        val err = refused(newest())
        err shouldBe NoWriteTime
        SourceReadLimits.isLimitError(err) shouldBe true
        contentKeys shouldBe empty
        ids(fetch("p/", Prefix)) shouldBe Vector("1", "2")
      }
    }

    "not matter on a skipped placeholder" in {
      serveAll(obj("p/a.csv", 1), FakeObject("p/_SUCCESS", "", written = Some("nonsense")))
      ids(newest()) shouldBe Vector("1")
    }
  }

  "a newest source on every read path" should {
    def twoFiles(): Unit = serveAll(obj("p/a.csv", 9, "id,fresh\n1,y\n"), obj("p/z.csv", 2, "id,stale\n2,n\n"))

    "test the newest object's metadata" in {
      twoFiles()
      test("p/", Prefix, Newest) shouldBe Right(())
      statKeys shouldBe List("p/a.csv")
      contentKeys shouldBe empty
    }

    "infer the newest object's columns only" in {
      twoFiles()
      infer("p/", Prefix, refreshMode = Newest).toOption.get.fields.map(_.name).toSet shouldBe Set("id", "fresh")
    }

    "preview its rows and say which object and when" in {
      twoFiles()
      val out = preview("p/", Prefix, Newest).toOption.get
      out.rows.map(_.asJsObject.fields.keySet) shouldBe Vector(Set("id", "fresh"))
      out.toString should include("p/a.csv")
      out.toString should include("2026-01-09T00:00:00Z")
    }

    "apply the run's row cap, naming the row cap and no object count" in {
      serveAll(obj("p/a.csv", 9, "id\n1\n2\n3\n"))
      val out = fetch("p/", Prefix, maxRows = 2, refreshMode = Newest)
      ids(out) shouldBe Vector("1", "2")
      out.toOption.get.truncated shouldBe true
      out.toOption.get.objectsRead shouldBe None
      infer("p/", Prefix, rowCap = Some(2), refreshMode = Newest).toOption.get.readNotice shouldBe
        Some("The newest matching object holds more rows than the 2-row run cap. Pipeline runs over this source will read only the first 2 rows.")
    }

    "read same as the union, and same stored as `same` likewise" in {
      twoFiles()
      ids(fetch("p/", Prefix, refreshMode = Some("same"))) shouldBe Vector("1", "2")
    }

    "refuse newest without objectMatch and an unknown mode, with no request" in {
      twoFiles()
      refused(fetch("p/a.csv", None, refreshMode = Newest)) should include("needs a prefix or a pattern")
      refused(fetch("p/", Prefix, refreshMode = Some("latest"))) should include("refreshMode must be")
      requestCount shouldBe 0
    }
  }
}

class S3NewestObjectReadSpec extends AnyWordSpec with NewestObjectReadBehaviours with S3MultiObjectHarness {
  override protected def driverCaps: Caps = Caps.Default.copy(maxBytes = 1000L)

  "an s3 listing" should {
    "be refused when an entry names LastModified twice" in {
      serve(Seq(FakeObject("p/a.csv", "id\n1\n", written = Some("2026-01-01T00:00:00Z</LastModified><LastModified>2026-01-02T00:00:00Z"))), 1000, _ => None, None)
      fetch("p/", Some("prefix"), refreshMode = Some("newest")) shouldBe Left(MultiObjectMessages.BadListing)
    }
  }
}

class GcsNewestObjectReadSpec extends AnyWordSpec with NewestObjectReadBehaviours with GcsMultiObjectHarness {
  override protected def driverCaps: Caps = Caps.Default.copy(maxBytes = 1000L)

  "a gcs listing" should {
    "go by when the content was written, not when metadata changed" in {
      serve(Seq(
        FakeObject("p/old.csv", "id\nold\n", extra = Map("updated" -> "2026-03-01T00:00:00Z"), written = Some("2026-01-01T00:00:00Z")),
        FakeObject("p/new.csv", "id\nnew\n", extra = Map("updated" -> "2026-02-01T00:00:00Z"), written = Some("2026-02-01T00:00:00Z"))
      ), 1000, _ => None, None)
      val out = fetch("p/", Some("prefix"), refreshMode = Some("newest")).toOption.get
      out.rows.map(_.asJsObject.fields("id")) shouldBe Vector(JsString("new"))
    }
  }
}
