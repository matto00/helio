package com.helio.domain.panels

import com.helio.services.pipelines.OutputConfigValidation
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._
import spray.json.DefaultJsonProtocol._

import java.nio.file.{Files, Paths}

/** HEL-1951 task 4.1 and the contract halves of 4.4: every accepted key and value, every rejection path, null handling,
 *  tolerance, no value echoed, the unsafe-key placeholder, did-you-mean, and that the request schemas, the shared
 *  fixtures and the `KeysDoc` sentence are the same table as `ChartOptionsRules`. */
class ChartOptionsRulesSpec extends AnyWordSpec with Matchers {

  private def opts(json: String): JsObject = JsObject("chartOptions" -> json.parseJson)
  private def check(written: String, stored: String = "{}"): Either[String, Unit] =
    ChartOptionsRules.validate(opts(written), if (stored == "{}") JsObject.empty else opts(stored))
  private def refusal(written: String, stored: String = "{}"): String =
    check(written, stored).left.getOrElse(fail(s"expected a refusal of $written"))

  private def read(path: String): JsObject = JsonParser(Files.readString(Paths.get(path))).asJsObject

  "every option the product reads" should {
    "be accepted with a valid value and with null" in {
      for ((entry, options) <- ChartOptionsRules.Entries; (key, rule) <- options) {
        val valid = rule match {
          case ChartOptionsRules.Bool            => "true"
          case ChartOptionsRules.Text            => "\"col\""
          case ChartOptionsRules.OneOf(values)   => s"\"${values.last}\""
          case ChartOptionsRules.Num(lo, hi, _)  => hi.toString
        }
        withClue(s"$entry.$key")(check(s"""{"$entry":{"$key":$valid}}""") shouldBe Right(()))
        withClue(s"$entry.$key null")(check(s"""{"$entry":{"$key":null}}""") shouldBe Right(()))
      }
      check("""{"line":null,"bar":{},"pie":null}""") shouldBe Right(())
      check("null") shouldBe Right(())
    }
    "accept the bounds and a fractional percent" in {
      check("""{"bar":{"barGapPct":0}}""") shouldBe Right(())
      check("""{"bar":{"barGapPct":100}}""") shouldBe Right(())
      check("""{"pie":{"donutHolePct":42.5}}""") shouldBe Right(())
      check("""{"histogram":{"binCount":2}}""") shouldBe Right(())
    }
  }

  "a violation" should {
    "name an unknown option path and suggest the near miss" in {
      val m = refusal("""{"bar":{"stacked":true}}""")
      m should startWith("Invalid chartOptions:")
      m should include("chartOptions.bar.stacked is not a bar option")
      m should include("did you mean stacking?")
    }
    "name an unknown entry, with and without a suggestion" in {
      refusal("""{"area":{}}""") should include("chartOptions.area is not a chartOptions entry")
      refusal("""{"heatmap":{}}""") should include("chartOptions.heatmap")
      refusal("""{"histograms":{}}""") should include("did you mean histogram?")
    }
    "name each wrong type or out-of-range value" in {
      refusal("""{"bar":{"stacking":"stack"}}""") should include("chartOptions.bar.stacking must be one of none, stacked, normalized (or null)")
      refusal("""{"line":{"smooth":"yes"}}""") should include("chartOptions.line.smooth must be a boolean (or null)")
      refusal("""{"pie":{"donutHolePct":95}}""") should include("chartOptions.pie.donutHolePct must be a number from 0 to 90 (or null)")
      refusal("""{"bar":{"barGapPct":-1}}""") should include("chartOptions.bar.barGapPct must be a number from 0 to 100 (or null)")
      refusal("""{"scatter":{"sizeField":3}}""") should include("chartOptions.scatter.sizeField must be a string (or null)")
      refusal("""{"line":"x"}""") should include("chartOptions.line must be an object (or null)")
      refusal("[]") should include("chartOptions must be an object (or null)")
    }
    "use the binCount message shape naming the path and its range" in {
      for (bad <- Seq("101", "1", "2.5", "\"5\"", "true"))
        refusal(s"""{"histogram":{"binCount":$bad}}""") shouldBe
          "Invalid chartOptions: chartOptions.histogram.binCount must be a whole number from 2 to 100 (or null)"
    }
    "never echo a request value" in {
      val secret = "SECRET-VALUE-1951"
      for (body <- Seq(s"""{"bar":{"stacked":"$secret"}}""", s"""{"bar":{"stacking":"$secret"}}""", s"""{"line":{"smooth":"$secret"}}""",
                       s"""{"$secret":{"x":1}}""", s"""{"bar":{"$secret":1}}""", s"""{"scatter":{"sizeField":["$secret"]}}"""))
        refusal(body) should not include secret
    }
    "print a free-text key as a placeholder, never the key" in {
      val m = refusal("""{"bar":{"drop table; --":1,"a b c":2}}""")
      m should include("chartOptions.bar.<unknown key>")
      m should not include "drop table"
      refusal("""{"bar":{"xxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx":1}}""") should include("<unknown key>")
    }
    "reject null for a never-stored unknown path" in {
      refusal("""{"bar":{"stacked":null}}""") should include("chartOptions.bar.stacked")
      refusal("""{"area":null}""") should include("chartOptions.area")
    }
    "list at most 10 problems and then count the rest, so size never grows with the caller's key count" in {
      val many = (1 to 40).map(i => s""""k$i":1""").mkString(",")
      val m    = refusal(s"""{"bar":{$many}}""")
      m should include("and 30 more")
      m.length should be < 1500
    }
  }

  "the tolerance rule (only what a write introduces or changes is judged)" should {
    val stored = """{"bar":{"stacked":true,"stacking":"stacked"},"area":{"x":1}}"""
    "accept a stored unknown path re-sent unchanged, alongside a changed valid one" in {
      check("""{"bar":{"stacked":true,"stacking":"normalized"},"area":{"x":1}}""", stored) shouldBe Right(())
    }
    "accept the whole chartOptions re-sent equal" in {
      check(stored, stored) shouldBe Right(())
    }
    "reject a stored unknown path changed to another value" in {
      refusal("""{"bar":{"stacked":false,"stacking":"stacked"}}""", stored) should include("chartOptions.bar.stacked")
      refusal("""{"area":{"x":2}}""", stored) should include("chartOptions.area")
    }
    "accept null clearing a stored unknown path, and a write that omits it" in {
      check("""{"bar":{"stacked":null}}""", stored) shouldBe Right(())
      check("""{"area":null}""", stored) shouldBe Right(())
      check("""{"bar":{"stacking":"none"}}""", stored) shouldBe Right(())
    }
    "judge a stored bad VALUE of a known option only when it changes" in {
      val badStored = """{"bar":{"stacking":"stack"}}"""
      check("""{"bar":{"stacking":"stack"}}""", badStored) shouldBe Right(())
      refusal("""{"bar":{"stacking":"other"}}""", badStored) should include("chartOptions.bar.stacking")
    }
  }

  "the contract surfaces" should {
    val schemaFiles = Vector(
      "../schemas/outputs/create-output-request.schema.json",
      "../schemas/outputs/update-output-request.schema.json",
      "../schemas/pipelines/create-pipeline-transactional-output-request.schema.json"
    )
    def chartOptionsSchema(file: String): JsObject = {
      def find(v: JsValue): Option[JsObject] = v match {
        case o: JsObject => o.fields.get("chartOptions").collect { case c: JsObject => c }.orElse(o.fields.values.flatMap(find).headOption)
        case _           => None
      }
      find(read(file)).getOrElse(fail(s"no chartOptions in $file"))
    }

    "type chartOptions in every Output request schema exactly as the rules table" in {
      for (file <- schemaFiles) {
        val props = chartOptionsSchema(file).fields("properties").asJsObject
        props.fields.keys.toVector.sorted shouldBe ChartOptionsRules.EntryNames.sorted
        for ((entry, options) <- ChartOptionsRules.Entries) {
          val optProps = props.fields(entry).asJsObject.fields("properties").asJsObject
          withClue(s"$file $entry")(optProps.fields.keys.toVector.sorted shouldBe options.map(_._1).sorted)
          for ((key, rule) <- options) {
            val s = optProps.fields(key).asJsObject
            def num(k: String) = s.fields.get(k).map(_.convertTo[Int])
            withClue(s"$file $entry.$key") {
              rule match {
                case ChartOptionsRules.Bool          => s.fields("type") shouldBe JsArray(JsString("boolean"), JsString("null"))
                case ChartOptionsRules.Text          => s.fields("type") shouldBe JsArray(JsString("string"), JsString("null"))
                case ChartOptionsRules.OneOf(values) => s.fields("enum") shouldBe JsArray((values.map(JsString(_)) :+ JsNull): _*)
                case ChartOptionsRules.Num(lo, hi, whole) =>
                  s.fields("type") shouldBe JsArray(JsString(if (whole) "integer" else "number"), JsString("null"))
                  (num("minimum"), num("maximum")) shouldBe ((Some(lo), Some(hi)))
              }
            }
          }
        }
      }
    }

    "carry the rules table in the KeysDoc sentence" in {
      OutputConfigValidation.KeysDoc should include(ChartOptionsRules.Doc)
      for ((entry, options) <- ChartOptionsRules.Entries; (key, _) <- options) ChartOptionsRules.Doc should include(key)
      ChartOptionsRules.Doc should include("bar { orientation (one of vertical/horizontal), stacking (one of none/stacked/normalized), barGapPct (number 0 to 100) }")
    }

    "agree with shared-test-fixtures/chart-options/enums.json and accept editor-full.json" in {
      val enums = read("../shared-test-fixtures/chart-options/enums.json")
      for ((entry, options) <- ChartOptionsRules.Entries; (key, rule) <- options) rule match {
        case ChartOptionsRules.OneOf(values) => enums.fields(s"$entry.$key").convertTo[Vector[String]] shouldBe values
        case _                               => enums.fields.keySet should not contain s"$entry.$key"
      }
      val full = read("../shared-test-fixtures/chart-options/editor-full.json")
      ChartOptionsRules.validate(JsObject("chartOptions" -> full), JsObject.empty) shouldBe Right(())
      // every option of the table is set in the fixture, so a new rule without a fixture value fails here
      for ((entry, options) <- ChartOptionsRules.Entries; (key, _) <- options)
        withClue(s"$entry.$key")(full.fields(entry).asJsObject.fields.keySet should contain(key))
    }
  }
}
