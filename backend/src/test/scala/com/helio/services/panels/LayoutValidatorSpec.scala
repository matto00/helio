package com.helio.services.panels

import com.helio.services.panels.LayoutValidator.{Overlap, OutOfBounds, Rect, Violation}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import java.nio.file.{Files, Paths}
import scala.util.Random

/** Asserts the backend validator against the SAME fixture the frontend `breakpointLayout.fixture.test.ts`
 *  reads (`shared-test-fixtures/layout-validity.json`), so client and server cannot drift on
 *  bounds/overlap semantics or column counts (HEL-1071). sbt runs with cwd `backend/`. */
class LayoutValidatorSpec extends AnyWordSpec with Matchers {

  private val fixture: JsObject =
    JsonParser(Files.readString(Paths.get("../shared-test-fixtures/layout-validity.json"))).asJsObject

  private def ints(v: JsValue): Int = v.asInstanceOf[JsNumber].value.toIntExact
  private def str(v: JsValue): String = v.asInstanceOf[JsString].value

  private val fixtureCols: Map[String, Int] =
    fixture.fields("cols").asJsObject.fields.map { case (k, v) => k -> ints(v) }

  private def rects(v: JsValue): Vector[Rect] =
    v.asInstanceOf[JsArray].elements.map { e =>
      val o = e.asJsObject.fields
      Rect(str(o("panelId")), ints(o("x")), ints(o("y")), ints(o("w")), ints(o("h")))
    }

  private def kind(v: Violation): String = v match {
    case _: Overlap     => "overlap"
    case _: OutOfBounds => "out_of_bounds"
  }

  /** Every item and every pair, with `Long` sums: the list `violations` must give while it is under its cap. */
  private def pairwise(items: Vector[Rect], cols: Int): Vector[(String, Vector[String])] = {
    val outside = items
      .filterNot(i => i.x >= 0 && i.y >= 0 && i.w >= 1 && i.h >= 1 && i.x.toLong + i.w <= cols)
      .map(i => ("out_of_bounds", Vector(i.id)))
    val shared = for {
      i <- items.indices.toVector
      j <- (i + 1) until items.length
      a = items(i)
      b = items(j)
      if a.x < b.x.toLong + b.w && a.x.toLong + a.w > b.x && a.y < b.y.toLong + b.h && a.y.toLong + a.h > b.y
    } yield ("overlap", Vector(a.id, b.id))
    outside ++ shared
  }

  private def got(items: Vector[Rect], cols: Int): Vector[(String, Vector[String])] =
    LayoutValidator.violations(items, cols).map(v => (kind(v), v.panelIds))

  "LayoutValidator over generated layouts" should {
    "list what comparing every pair lists, in the same order" in {
      val rnd = new Random(2339)
      def value(lo: Int, hi: Int): Int =
        if (rnd.nextInt(60) == 0) Vector(Int.MaxValue, Int.MaxValue - 1, Int.MinValue)(rnd.nextInt(3)) else lo + rnd.nextInt(hi - lo + 1)
      var valid   = 0
      var invalid = 0
      (1 to 1500).foreach { round =>
        val cols   = Vector(2, 4, 8, 12)(rnd.nextInt(4))
        val n      = if (round % 3 == 0) rnd.nextInt(6) else rnd.nextInt(45)
        val spread = 1 + rnd.nextInt(if (round % 2 == 0) 8 else 200)
        val tidy   = round % 5 == 0
        val items = Vector.tabulate(n) { i =>
          if (tidy) Rect(s"p$i", value(0, cols - 1), value(0, spread), 1, value(1, 2))
          else Rect(s"p$i", value(-2, cols + 1), value(-2, spread), value(-1, cols), value(-1, 6))
        }
        val expected = pairwise(items, cols)
        if (expected.size <= 1000) {
          withClue(s"round $round, cols $cols, $items: ") {
            got(items, cols) shouldBe expected
            LayoutValidator.isValid(items, cols) shouldBe expected.isEmpty
          }
          if (expected.isEmpty) valid += 1 else invalid += 1
        }
      }
      valid should be > 100
      invalid should be > 500
    }

    "stop at 1,000 overlapping pairs, each a real and different pair" in {
      val found = got(Vector.tabulate(200)(i => Rect(s"p$i", 0, 0, 1, 1)), 12)
      found.size shouldBe 1000
      found.distinct.size shouldBe 1000
      found.map(_._1).distinct shouldBe Vector("overlap")
    }

    "stop at 1,000 items out of bounds, in input order" in {
      val items = Vector.tabulate(1500)(i => Rect(s"p$i", 12, i * 2, 1, 1))
      got(items, 12) shouldBe pairwise(items, 12).take(1000)
    }

    "count items out of bounds and overlapping pairs against one total" in {
      val outside = Vector.tabulate(600)(i => Rect(s"o$i", 12, i * 2, 1, 1))
      val stacked = Vector.tabulate(100)(i => Rect(s"p$i", 0, 0, 1, 1))
      val found   = got(outside ++ stacked, 12)
      found.size shouldBe 1000
      found.count(_._1 == "out_of_bounds") shouldBe 600
    }
  }

  "the backend column counts" should {
    "equal the fixture's (and so the frontend's dashboardGridCols)" in {
      LayoutBreakpointScaling.breakpointCols shouldBe fixtureCols
    }
  }

  "LayoutValidator.violations" should {
    val cases = fixture.fields("cases").asInstanceOf[JsArray].elements
    cases should not be empty

    cases.foreach { c =>
      val o = c.asJsObject.fields
      s"agree with the fixture: ${str(o("name"))}" in {
        val bp = str(o("breakpoint"))
        fixtureCols(bp) shouldBe LayoutBreakpointScaling.breakpointCols(bp)
        val got = LayoutValidator.violations(rects(o("items")), fixtureCols(bp))
        val expected = o("violations").asInstanceOf[JsArray].elements.map { v =>
          val vo = v.asJsObject.fields
          (str(vo("kind")), vo("panelIds").asInstanceOf[JsArray].elements.map(str))
        }
        got.map(v => (kind(v), v.panelIds)) shouldBe expected
        LayoutValidator.isValid(rects(o("items")), fixtureCols(bp)) shouldBe o("valid").asInstanceOf[JsBoolean].value
      }
    }
  }
}
