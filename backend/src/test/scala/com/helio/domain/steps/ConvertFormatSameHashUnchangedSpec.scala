package com.helio.domain.steps

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import scala.util.{Random, Try}

/** HEL-2212 task 3.1: the duplicate-header and inconsistent-keys decisions of `convertformat` are the ones the Scala sets gave, results and named failures
 *  included, on seeded generated cells (the reference below is the replaced `distinct` / `toSet` logic). */
class ConvertFormatSameHashUnchangedSpec extends AnyWordSpec with Matchers {

  private val names = Vector("a", "b", "c", "d", "e", "Aa", "BB", "AaAa", "BBBB", "AaBB", "BBAa", "x y")

  private def run(from: String, to: String, text: String): Try[Any] =
    Try(ConvertFormatStep.apply(Seq(Map[String, Any]("c" -> text)), ConvertFormatConfig("c", from, to, "out"), None).head("out"))

  private def quote(s: String): String = "\"" + s + "\""

  "csv to json" should {
    "refuse a duplicate header name, as `distinct` did, and read every other header as before" in {
      val r = new Random(21L)
      (1 to 300).foreach { _ =>
        val header = Vector.fill(1 + r.nextInt(8))(names(r.nextInt(names.size)))
        val csv    = header.mkString(",") + "\n" + header.map(_ => "1").mkString(",")
        val result = run("csv", "json", csv)
        if (header.distinct.length != header.length) result.failed.get.getMessage shouldBe "convertformat csv-malformed: header contains a duplicate column name"
        else result.get.toString shouldBe "[" + header.map(h => quote(h) + ":\"1\"").mkString("{", ",", "}") + "]"
      }
    }
  }

  "json to csv" should {
    "refuse objects that do not share a key set, as `toSet` did, and keep the first object's key order" in {
      val r = new Random(22L)
      (1 to 300).foreach { _ =>
        val keySets = Vector.fill(1 + r.nextInt(4)) {
          if (r.nextInt(3) == 0) r.shuffle(names.take(4)).take(2 + r.nextInt(3)) else names.take(4)
        }
        val keysOf = keySets.map(_.distinct)
        val json   = keysOf.map(ks => ks.map(k => quote(k) + ":\"v\"").mkString("{", ",", "}")).mkString("[", ",", "]")
        val result = run("json", "csv", json)
        if (keysOf.exists(_.toSet != keysOf.head.toSet)) result.failed.get.getMessage shouldBe "convertformat json-inconsistent-keys: objects do not share the same key set"
        else result.get.toString.linesIterator.next() shouldBe keysOf.head.mkString(",")
      }
    }

    "refuse an object with the same number of keys but one different (guard: the size check alone is not enough)" in {
      run("json", "csv", """[{"a":"1","b":"2"},{"a":"1","c":"2"}]""").failed.get.getMessage should include("json-inconsistent-keys")
      run("json", "csv", """[{"a":"1","b":"2"},{"a":"1"}]""").failed.get.getMessage should include("json-inconsistent-keys")
      run("json", "csv", """[{"a":"1","b":"2"},{"b":"3","a":"4"}]""").get.toString shouldBe "a,b\n1,2\n4,3"
    }
  }
}
