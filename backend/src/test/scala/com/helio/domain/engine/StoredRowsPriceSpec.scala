package com.helio.domain.engine

import com.helio.domain.model.{DataSourceId, StoredDelivery, StoredRowsCap, StoredShape, StoredWebhookRows, UserId, WebhookSource, WebhookSourceConfig}
import com.helio.services.sources.WebhookPayloadReader
import org.apache.pekko.util.ByteString
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import java.nio.file.{Files, Paths}
import java.time.Instant
import scala.collection.immutable.TreeSet
import scala.concurrent.ExecutionContext

/** HEL-606 tasks 1.4 and 1.5: the stored price is the read's claim, and the columns are inferred under the paths already decided. */
class StoredRowsPriceSpec extends AnyWordSpec with Matchers {

  private val engine = new InProcessPipelineEngine(fileSystem = null)(ExecutionContext.global)
  private val source = WebhookSource(DataSourceId("s"), "hook", UserId("u"), Instant.EPOCH, Instant.EPOCH, WebhookSourceConfig())
  private val none   = JsonFlattener.KnownPaths(Set.empty, Set.empty)

  private def parsed(body: String, known: JsonFlattener.KnownPaths = none): WebhookPayloadReader.Payload =
    WebhookPayloadReader.readIncremental(ByteString(body), None, known).fold(r => fail(r.message), identity)

  private def claimOf(delivery: StoredDelivery, incremental: Boolean): Long =
    engine.preReadClaim(source, PreRead.WebhookRows(StoredWebhookRows(Vector(delivery), None, 0L, incremental, 10)))

  "a stored price" should {
    "be what a read claims for the delivery, and a scan of the text when there are no long nested names" in {
      val payload = parsed("""[{"a":1,"o":{"b":"x"}},{"a":2,"o":{"b":"y"}}]""")
      val price   = payload.incremental.get.heapBytes
      price shouldBe StoredRowsPrice.textClaim(payload.rows)
      claimOf(StoredDelivery(payload.rows, 0, payload.byteCount, Some(price)), incremental = true) shouldBe price
      claimOf(StoredDelivery(payload.rows, 0, payload.byteCount, None), incremental = false) shouldBe price
    }

    "add two bytes for each repeated nested-name character past the free 64" in {
      val parent  = "p" * 100
      val payload = parsed(s"""[{"$parent":{"a":1}},{"$parent":{"a":2}}]""")
      // The name `p...p.a` is 102 characters long as JSON counts it: 38 past the free ones, in each of two rows.
      payload.incremental.get.heapBytes shouldBe StoredRowsPrice.textClaim(payload.rows) + 2L * 2 * 38
    }

    "count a delivery without one at 128 bytes a byte in incremental mode" in {
      claimOf(StoredDelivery("""[{"a":1}]""", 0, 9, None), incremental = true) shouldBe 9L * 128
    }
  }

  "the shipped row cap" should {
    "be the number the client states (shared-test-fixtures)" in {
      val fixture = Files.readString(Paths.get("../shared-test-fixtures/webhook-stored-rows-cap.json")).parseJson.asJsObject
      fixture.fields("maxRows") shouldBe JsNumber(StoredRowsCap.Default.maxRows)
    }
  }

  "columns inferred under decided paths" should {
    "keep a decided struct separate and a decided map whole, and report the new paths and null-only columns" in {
      val rows    = (1 to 5).map(i => s"""{"s":{"k$i":1},"m":{"x":$i},"n":null}""").mkString("[", ",", "]")
      val payload = parsed(rows, JsonFlattener.KnownPaths(Set("s"), Set("m")))
      payload.schema.get.map(_.name) shouldBe Vector("m", "n", "s.k1", "s.k2", "s.k3", "s.k4", "s.k5")
      val facts = payload.incremental.get
      facts.structPaths shouldBe TreeSet("s")
      facts.mapPaths shouldBe TreeSet("m")
      facts.untyped shouldBe TreeSet("n")
    }

    "keep what is under a map path out of the recorded paths" in {
      val rows = (1 to 5).map(i => s"""{"m":{"k$i":{"deep":1}}}""").mkString("[", ",", "]")
      val facts = parsed(rows).incremental.get
      facts.mapPaths shouldBe TreeSet("m")
      facts.structPaths shouldBe empty
    }
  }

  "the column merge" should {
    def field(name: String, t: String, nullable: Boolean) = SchemaField(name, t, Some(nullable))
    def columns(untyped: String*)(fields: SchemaField*)   = ColumnMerge.Columns(fields.toVector, TreeSet(untyped: _*))

    "join types, mark what one side lacks as nullable and let the first value type an untyped column" in {
      val merged = ColumnMerge.merge(
        columns("d")(field("a", "integer", false), field("d", "string", true), field("t", "timestamp", false), field("gone", "boolean", false)),
        columns("u")(field("a", "float", false), field("d", "integer", false), field("t", "string", false), field("u", "string", true)))
      merged.fields.map(f => (f.name, f.`type`, f.nullable.contains(true))) shouldBe Vector(
        ("a", "float", false), ("d", "integer", true), ("gone", "boolean", true), ("t", "string", false), ("u", "string", true))
      merged.untyped shouldBe TreeSet("u")
    }

    "refuse recorded paths over their limits" in {
      val many = StoredShape(structPaths = TreeSet((1 to 10001).map(_.toString): _*))
      ColumnMerge.violation(Vector.empty, many) shouldBe Some(ColumnMerge.TooManyPathsMessage)
      val long = StoredShape(mapPaths = TreeSet("x" * 640001))
      ColumnMerge.violation(Vector.empty, long) shouldBe Some(ColumnMerge.TooManyPathsMessage)
      ColumnMerge.violation(Vector.empty, StoredShape()) shouldBe None
    }
  }
}
