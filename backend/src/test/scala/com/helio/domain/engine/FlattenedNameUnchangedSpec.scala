package com.helio.domain.engine

import com.helio.testsupport.InferenceResults._
import com.helio.testsupport.LegacyFlattening
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import scala.util.Random

/** HEL-2205: the bounded flattening and the one-pass display name give exactly the output of the code they replaced, on seeded generated input. */
class FlattenedNameUnchangedSpec extends AnyWordSpec with Matchers {

  private val keyPool: Vector[String] = Vector(
    "a", "b", "id", "name", "stats", "Stats", "pts_ppr", "a.b", "", "Ångström", "中文", "İstanbul", "ΟΔΟΣ", "x_Y", "ABC", "aBC", ".lead", "trail.", "_u_",
    "camelCaseKey", "HTTPServer", "a b", "q\"uote", "back\\slash", "tab\tkey"
  ) ++ (1 to 30).map(i => s"m$i")

  private def key(r: Random): String = keyPool(r.nextInt(keyPool.size))

  private def value(r: Random, depth: Int): JsValue = r.nextInt(if (depth > 12) 5 else 8) match {
    case 0 => JsNumber(r.nextInt(100))
    case 1 => JsString("s" + r.nextInt(10))
    case 2 => JsNull
    case 3 => JsBoolean(r.nextBoolean())
    case 4 => JsArray(JsNumber(1), JsString("x"))
    case 5 => JsObject()
    case _ => obj(r, depth + 1)
  }

  private def obj(r: Random, depth: Int): JsObject = {
    val n = r.nextInt(5)
    // Now and then a map-like object: a few of many different keys, so it is classified as a map across rows.
    if (r.nextInt(6) == 0) JsObject((0 until 1 + r.nextInt(3)).map(_ => s"k${r.nextInt(60)}" -> (JsNumber(r.nextInt(9)): JsValue)).toMap)
    else JsObject((0 until n).map(_ => key(r) -> value(r, depth)).toMap)
  }

  private def batch(seed: Long): Vector[JsObject] = {
    val r = new Random(seed)
    // Rows share a few top-level keys so that classification sees objects at the same path in several rows.
    val random = Vector.fill(1 + r.nextInt(8))(JsObject((0 until 1 + r.nextInt(4)).map(_ => key(r) -> obj(r, 0).asInstanceOf[JsValue]).toMap))
    // Every third batch also holds a genuine map: five or more rows, each with one different key under the same path (coverage under a quarter, no common key).
    if (seed % 3 != 0) random
    else
      random ++ (0 until 5 + r.nextInt(4)).map { i =>
        JsObject("mapped" -> JsObject(s"id$i" -> JsObject("x" -> JsNumber(i))), key(r) -> value(r, 0))
      }
  }

  "The bounded flattening" should {
    "classify, flatten, infer and materialise as the unbounded code did on 600 generated batches" in {
      var withMaps   = 0
      var withLeaves = 0
      (1L to 600L).foreach { seed =>
        val rows     = batch(seed)
        val legacy   = LegacyFlattening.detectMapPaths(rows)
        val current  = unwrap(JsonFlattener.detectMapPaths(rows))
        withClue(s"seed $seed map paths: ")(current shouldBe legacy)
        if (legacy.nonEmpty) withMaps += 1
        rows.foreach { row =>
          val expected = LegacyFlattening.leaves(row, legacy)
          withClue(s"seed $seed leaves: ")(JsonFlattener.leaves(row, current) shouldBe expected)
          withClue(s"seed $seed flattened object: ")(JsonFlattener.flattenJsObject(row, current) shouldBe JsObject(expected.toMap))
          if (expected.nonEmpty) withLeaves += 1
          withClue(s"seed $seed engine row: ")(PipelineRowJson.jsRowToRow(row, current).keySet shouldBe expected.map(_._1).toSet)
        }
        val paths  = rows.flatMap(row => LegacyFlattening.leaves(row, legacy).map(_._1)).distinct.sorted
        val schema = unwrap(SchemaInferenceEngine.inferSchemaFromRows(rows))
        withClue(s"seed $seed schema names: ")(schema.fields.map(_.name) shouldBe paths)
        withClue(s"seed $seed schema display names: ")(schema.fields.map(_.displayName) shouldBe paths.map(LegacyFlattening.displayName))
      }
      // The generator must actually reach the interesting cases, or the comparison proves little.
      withMaps should be > 20
      withLeaves should be > 1000
    }
  }

  "Colliding paths" should {
    // How many pairs a walk emits before duplicates are removed (no map paths: a single row has none).
    def emitted(o: JsObject, depth: Int): Int = o.fields.values.map {
      case n: JsObject if depth < 9 => emitted(n, depth + 1)
      case _                        => 1
    }.sum

    "keep the last pair in walk order, as before, in either order of keys" in {
      val rows = Seq(
        JsObject("a.b" -> JsNumber(1), "a" -> JsObject("b" -> JsNumber(2))),
        JsObject("a" -> JsObject("b" -> JsNumber(2)), "a.b" -> JsNumber(1)),
        // More than four top-level keys: a hashed map iterates in another order.
        JsObject("k1" -> JsNumber(0), "a.b" -> JsNumber(1), "k2" -> JsNumber(0), "a" -> JsObject("b" -> JsNumber(2)), "k3" -> JsNumber(0), "k4" -> JsNumber(0), "k5" -> JsNumber(0)),
        JsObject("k1" -> JsNumber(0), "a" -> JsObject("b" -> JsNumber(2)), "k2" -> JsNumber(0), "a.b" -> JsNumber(1), "k3" -> JsNumber(0), "k4" -> JsNumber(0), "k5" -> JsNumber(0))
      )
      rows.foreach(row => JsonFlattener.leaves(row, Set.empty) shouldBe LegacyFlattening.leaves(row, Set.empty))
    }
    "match the old code on 500 generated rows whose keys collide with different values" in {
      val pool = Vector("a", "a.b", "b", "x", "x.y", "x.y.z", "y.z", "y", "z")
      var collided = 0
      (1L to 500L).foreach { seed =>
        val r = new Random(seed)
        def build(depth: Int): JsObject =
          JsObject((0 until 2 + r.nextInt(7)).map { _ =>
            pool(r.nextInt(pool.size)) -> (if (depth < 3 && r.nextInt(3) == 0) build(depth + 1) else JsNumber(r.nextInt(1000)): JsValue)
          }.toMap)
        val row      = build(0)
        val expected = LegacyFlattening.leaves(row, Set.empty)
        withClue(s"seed $seed: ")(JsonFlattener.leaves(row, Set.empty) shouldBe expected)
        if (expected.size < emitted(row, 0)) collided += 1
      }
      withClue("the generator must produce collisions: ")(collided should be > 100)
    }
  }

  "displayName" should {
    "match the per-character version on edge cases" in {
      val cases = Seq(
        "", ".", "_", "..", "a.", ".a", "_a", "a_", "a..b", "a__b", "AB", "aBC", "ABc", "aB", "A", "Ab_Cd.eF", "camelCaseKey", "HTTPServer", "ΟΔΟΣ", "ΟΔΟΣ.ΟΔΟΣ",
        "οδος", "İstanbul", "iİ", "ß", "ǅx", "ǅ", "中文Key", "key中文", "a b", " lead", "trail ", "x_Y_Z", "1st_place", "A1B2", "snake_caseAndCamel.dotted"
      )
      cases.foreach(name => withClue(s"""name "$name": """)(SchemaInferenceEngine.displayName(name) shouldBe LegacyFlattening.displayName(name)))
    }
    "match the per-character version on 20,000 random names" in {
      val alphabet = "aAbBzZ0_.. ΣσςÅåİiß中ǅ\"\\\t".toVector
      val r        = new Random(2205L)
      (1 to 20000).foreach { _ =>
        val name = String.valueOf(Array.fill(r.nextInt(14))(alphabet(r.nextInt(alphabet.size))))
        withClue(s"""name "$name": """)(SchemaInferenceEngine.displayName(name) shouldBe LegacyFlattening.displayName(name))
      }
    }
  }
}
