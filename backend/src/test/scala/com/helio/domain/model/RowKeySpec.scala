package com.helio.domain.model

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

class RowKeySpec extends AnyWordSpec with Matchers {

  private def parse(json: String): Either[String, RowKey] = RowKey.fromJson(json.parseJson)

  private def names(n: Int): String = (1 to n).map(i => s""""c$i"""").mkString("[", ",", "]")

  "a row key" should {
    "be read and written back" in {
      val key = RowKey(Vector("id", "data.object.id"), RowKeep.Last)
      parse("""{"columns":["id","data.object.id"],"keep":"last"}""") shouldBe Right(key)
      RowKey.fromJson(RowKey.toJson(key)) shouldBe Right(key)
      parse(s"""{"columns":${names(10)},"keep":"first"}""").map(_.keep) shouldBe Right(RowKeep.First)
      parse(s"""{"columns":["${"x" * 1000}"],"keep":"first"}""").isRight shouldBe true
    }

    "be refused with a message for every bad shape" in {
      val bad = Vector(
        "[]", "\"id\"", """{"keep":"last"}""", """{"columns":["id"]}""", """{"columns":[],"keep":"last"}""",
        s"""{"columns":${names(11)},"keep":"last"}""", """{"columns":["a","a"],"keep":"last"}""", """{"columns":[""],"keep":"last"}""",
        s"""{"columns":["${"x" * 1001}"],"keep":"last"}""", """{"columns":[1],"keep":"last"}""", """{"columns":"id","keep":"last"}""",
        """{"columns":["id"],"keep":"newest"}""", """{"columns":["id"],"keep":1}""", "{\"columns\":[\"a\\u0000\"],\"keep\":\"last\"}",
        """{"columns":["id"],"keep":"last","other":1}"""
      )
      bad.foreach(json => withClue(json.take(80))(parse(json).isLeft shouldBe true))
    }
  }
}
