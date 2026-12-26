package com.helio.api.routes.sources

import com.helio.testsupport.WebhookIncrementalFixture
import spray.json._

/** HEL-606 task 3.4: the columns of different deliveries merge into one list, and a nested path keeps the shape it was first given. */
class WebhookIncrementalColumnsSpec extends WebhookIncrementalFixture {

  private def lastRow(id: String): JsObject = previewRows(id).last.asJsObject

  private def refusedUnchanged(id: String, token: String, body: String, say: String): Unit = {
    val before = (storedPayloads(id), storedSchema(id))
    val reply  = post(id, token, body)
    withClue(reply.body.take(300)) {
      reply.status shouldBe 422
      reply.body should include(say)
    }
    (storedPayloads(id), storedSchema(id)) shouldBe before
  }

  "the merged column list" should {
    "add a new column, give a null-only column its first type and widen integers to floats" in {
      val (id, token) = newIncremental()
      accept(id, token, """{"a":1,"d":null}""")
      accept(id, token, """{"a":2.5,"d":5,"b":"x"}""")
      columns(id) shouldBe Map("a" -> ("float" -> false), "b" -> ("string" -> true), "d" -> ("integer" -> true))
      rowCountOf(runResult(pipelineOver(id))) shouldBe 2
    }

    "mark a column missing from a later delivery as nullable" in {
      val (id, token) = newIncremental()
      accept(id, token, """{"a":1,"b":true}""")
      accept(id, token, """{"a":2}""")
      columns(id) shouldBe Map("a" -> ("integer" -> false), "b" -> ("boolean" -> true))
    }

    "turn a column into a string column when the types clash, keeping the earlier rows" in {
      val (id, token) = newIncremental()
      accept(id, token, """{"a":1}""")
      accept(id, token, """{"a":"many"}""")
      columns(id)("a")._1 shouldBe "string"
      rowCountOf(runResult(pipelineOver(id))) shouldBe 2
    }
  }

  "a nested path" should {
    "stay separate columns when a later delivery's objects would be read as a map" in {
      val (id, token) = newIncremental()
      accept(id, token, """{"p":{"amount":1}}""")
      accept(id, token, """{"p":{"amount":2}}""")
      accept(id, token, (1 to 5).map(i => s"""{"p":{"k$i":$i}}""").mkString("[", ",", "]"))
      columns(id).keySet shouldBe (Set("p.amount") ++ (1 to 5).map(i => s"p.k$i"))
      previewRows(id).map(_.asJsObject.fields.get("p.amount")).take(2) shouldBe Vector(Some(JsNumber(1)), Some(JsNumber(2)))
    }

    "be kept as one column when the delivery that first holds it reads it as a map" in {
      val (id, token) = newIncremental()
      accept(id, token, (1 to 5).map(i => s"""{"m":{"k$i":$i}}""").mkString("[", ",", "]"))
      columns(id).keySet shouldBe Set("m")
      // One event alone would read as separate columns; the recorded map path keeps it one.
      accept(id, token, """{"m":{"k9":9}}""")
      columns(id).keySet shouldBe Set("m")
      lastRow(id).fields.keySet shouldBe Set("m")
    }

    "merge a literal dotted key with the nested one" in {
      val (id, token) = newIncremental()
      accept(id, token, """{"a.b":1}""")
      accept(id, token, """{"a":{"b":"x"}}""")
      columns(id).keySet shouldBe Set("a.b")
      columns(id)("a.b")._1 shouldBe "string"
    }
  }

  "a delivery the merged list cannot take" should {
    "be refused at 1,001 columns, and taken at 1,000" in {
      val (id, token) = newIncremental()
      def keys(from: Int, to: Int) = (from to to).map(i => s""""c$i":1""").mkString("{", ",", "}")
      accept(id, token, keys(1, 600))
      accept(id, token, keys(601, 1000))
      columns(id) should have size 1000
      refusedUnchanged(id, token, keys(1001, 1001), "1000 columns")
    }

    "be refused when the column names together pass 640,000 characters" in {
      val (id, token) = newIncremental()
      def keys(batch: Int) = (1 to 200).map(i => s""""b${batch}_$i${"x" * 1100}":1""").mkString("{", ",", "}")
      accept(id, token, keys(1))
      accept(id, token, keys(2))
      refusedUnchanged(id, token, keys(3), "column names")
    }

    "be refused when more than 8 column names would share a hash code" in {
      // "Aa" and "BB" hash alike, so their 4-fold concatenations give 16 names with one hash code.
      val names = (0 until 16).map(i => (0 until 4).map(bit => if ((i >> bit & 1) == 0) "Aa" else "BB").mkString)
      val (id, token) = newIncremental()
      accept(id, token, names.take(8).map(n => s""""$n":1""").mkString("{", ",", "}"))
      refusedUnchanged(id, token, s"""{"${names(8)}":1}""", "hash code")
    }

    "be refused when the recorded nested paths pass 10,000, though they make no column" in {
      val (id, token) = newIncremental()
      def empties(batch: Int) = (1 to 999).map(i => s""""p${batch}_$i":{}""").mkString("""{"o":{""", ",", "}}")
      (1 to 10).foreach(b => accept(id, token, empties(b)))
      refusedUnchanged(id, token, empties(11), "nested")
    }
  }
}
