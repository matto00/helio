package com.helio.domain.connectors

import com.helio.domain.engine.{FileSourceMessages, SchemaReadLimits, SourceReadLimits}
import com.helio.services.sources.formats.ObjectFormatLimits.Caps
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import scala.concurrent.Await
import scala.concurrent.duration._

/** HEL-583 task 7.4: the union itself. */
class ObjectUnionRowsSpec extends AnyWordSpec with Matchers {

  private def rows(json: String): Vector[JsValue] = json.parseJson.asInstanceOf[JsArray].elements

  private def union(maxCells: Long, objects: String*): Either[String, Vector[JsValue]] = {
    val in    = objects.toVector.zipWithIndex.map { case (o, i) => ObjectRows(i + 1, rows(o)) }
    val tally = RestRowEstimate.tally(in.flatMap(_.rows))
    ObjectRowUnion.union(in, maxCells, 1L << 30, tally, 0L, null)
  }

  private def union(objects: String*): Either[String, Vector[JsValue]] = union(1000000L, objects: _*)

  "the union" should {
    "flatten nested columns of every object before filling" in {
      union("""[{"a":{"x":1}}]""", """[{"a":{"y":2}}]""") shouldBe
        Right(Vector(JsObject("a.x" -> JsNumber(1), "a.y" -> JsNull), JsObject("a.x" -> JsNull, "a.y" -> JsNumber(2))))
    }

    "classify maps over all rows, a map becoming its JSON text" in {
      // Disjoint keys under `m` across four rows of two objects: a map by the union's rule, though each object alone holds too few rows to say.
      val out = union("""[{"m":{"k1":1,"k2":1,"k3":1}},{"m":{"k4":1,"k5":1,"k6":1}}]""",
        """[{"m":{"k7":1,"k8":1,"k9":1}},{"m":{"k10":1,"k11":1,"k12":1}},{"m":{"k13":1,"k14":1,"k15":1}}]""").toOption.get
      out.map(_.asJsObject.fields.keySet).distinct shouldBe Vector(Set("m"))
      out.head.asJsObject.fields("m") shouldBe JsString("""{"k1":1,"k2":1,"k3":1}""")
    }

    "keep an all-null column, and let null agree with any type" in {
      union("""[{"a":null,"b":null}]""", """[{"a":null,"b":2}]""", """[{"a":null,"b":null}]""").map(_.size) shouldBe Right(3)
    }

    "widen integer with float and timestamp with text, as inference does within one object" in {
      union("""[{"a":1,"t":"2026-01-01"}]""", """[{"a":1.5,"t":"later"}]""").map(_.size) shouldBe Right(2)
    }

    "refuse number against text, boolean against text and number against boolean, naming positions only" in {
      for ((a, b) <- Seq(("1", "\"x\""), ("true", "\"x\""), ("1", "true"))) {
        union(s"""[{"c":0.5,"secret":$a}]""", s"""[{"c":0.5,"secret":$b}]""") shouldBe Left(MultiObjectMessages.typeClash(2, 2))
      }
    }

    "leave a mix inside one object as text, which then agrees with text and not with a number" in {
      union("""[{"a":1},{"a":"x"}]""", """[{"a":"y"}]""").map(_.size) shouldBe Right(3)
      union("""[{"a":1},{"a":"x"}]""", """[{"a":2}]""") shouldBe Left(MultiObjectMessages.typeClash(2, 1))
    }

    "never let CSV against CSV clash" in {
      union("""[{"a":"1"}]""", """[{"a":"x"}]""").map(_.size) shouldBe Right(2)
    }

    "refuse names that share a hash code only together, with advice that fits a union" in {
      // "Aa" and "BB" share a hash code, so do all their concatenations: 16 names of one hash, 8 per object.
      val names = (0 until 16).map(i => (3 to 0 by -1).map(b => if ((i & (1 << b)) == 0) "Aa" else "BB").mkString)
      def obj(part: Seq[String]) = JsArray(JsObject(part.map(_ -> (JsNumber(1): JsValue)).toMap)).compactPrint
      union(obj(names.take(8))).isRight shouldBe true
      union(obj(names.take(8)), obj(names.drop(8))) shouldBe Left(SourceReadLimits.HeaderSameHashMessage)
    }

    "word every shared nested-name and column refusal for a file source, keeping each a limit error" in {
      val shared = Seq(SourceReadLimits.FlattenSameHashMessage, SourceReadLimits.NestedNamesTooLongMessage, SchemaReadLimits.TooManyColumnsMessage,
        SchemaReadLimits.TooWideMessage)
      val worded = shared.map(FileSourceMessages.of)
      worded shouldBe Seq(SourceReadLimits.HeaderSameHashMessage, FileSourceMessages.NamesTooLongMessage, FileSourceMessages.TooManyColumnsMessage,
        FileSourceMessages.TooWideMessage)
      worded.filter(_.contains("root selector")) shouldBe empty
      worded.filterNot(SourceReadLimits.isLimitError) shouldBe empty
      FileSourceMessages.of("Some other failure") shouldBe "Some other failure"
    }

    "refuse more cells than the limit, counting the filled ones" in {
      union(4L, """[{"a":1}]""", """[{"b":1}]""").map(_.size) shouldBe Right(2)
      val err = union(3L, """[{"a":1}]""", """[{"b":1}]""").left.toOption.get
      err shouldBe MultiObjectMessages.cells(3L)
      SourceReadLimits.isLimitError(err) shouldBe true
    }

    "use the format's own cell cap" in {
      Caps.Default.maxCells should be > 0L
    }
  }
}

/** HEL-583 task 7.4: the SPI read, the run read, the preview and the inferred columns are the same rows. */
trait SameRowsBehaviours extends Matchers { this: AnyWordSpec with MultiObjectHarness =>

  protected def spiAndPreview(key: String, rowCap: Int): (Either[String, FetchOutcome], Either[String, FetchOutcome], Either[String, FetchOutcome])

  "a prefix source" should {
    "give the same rows through the SPI and the run path, and preview the first 10 of them with the run's columns" in {
      serve((1 to 12).map(i => FakeObject(f"p/$i%02d.json", if (i == 12) """[{"id":12,"late":true}]""" else s"""[{"id":$i}]""")), 1000, _ => None, None)
      val (run, spi, preview) = spiAndPreview("p/", 1000)
      spi shouldBe run
      preview.map(_.rows) shouldBe run.map(_.rows.take(10))
      preview.toOption.get.rows.head.asJsObject.fields.keySet shouldBe Set("id", "late")
    }
  }
}

class GcsSameRowsSpec extends AnyWordSpec with GcsMultiObjectHarness with SameRowsBehaviours {
  protected def spiAndPreview(key: String, rowCap: Int): (Either[String, FetchOutcome], Either[String, FetchOutcome], Either[String, FetchOutcome]) = {
    val config = gcsConfig(key, Some("prefix"), rowCap = Some(rowCap))
    (fetch(key, Some("prefix"), rowCap, None),
      Await.result(driver.fetch(config, rowCap, ConnectorResolveContext.Owned(caller))(gcsEc), 30.seconds),
      Await.result(driver.preview(config, caller.id), 30.seconds))
  }
}

class S3SameRowsSpec extends AnyWordSpec with S3MultiObjectHarness with SameRowsBehaviours {
  protected def spiAndPreview(key: String, rowCap: Int): (Either[String, FetchOutcome], Either[String, FetchOutcome], Either[String, FetchOutcome]) = {
    val config = s3Config(key, Some("prefix"), rowCap = Some(rowCap))
    (fetch(key, Some("prefix"), rowCap, None),
      Await.result(driver.fetch(config, rowCap, ConnectorResolveContext.Owned(caller))(s3Ec), 30.seconds),
      Await.result(driver.preview(config, caller.id), 30.seconds))
  }
}
