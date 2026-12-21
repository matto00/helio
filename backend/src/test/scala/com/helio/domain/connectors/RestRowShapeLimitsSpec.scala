package com.helio.domain.connectors

import com.helio.domain.engine.SourceReadLimits
import com.helio.domain.model.RowShape
import com.helio.testsupport.AllocationProbe
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

/** Each bound of header-row shaping, over ONE bound only per input so a removed check shows in exactly its own test. Inputs are built
 *  directly as JSON values (never as text) and sized so that, on code without the bounds, the read still finishes within the heap. */
class RestRowShapeLimitsSpec extends AnyWordSpec with Matchers {

  private val EmptyRow = JsArray.empty

  private def shapedOf(header: Vector[JsValue], rows: Vector[JsValue]): Either[String, Vector[JsValue]] =
    RestRootSelector.rows(JsObject("values" -> JsArray(JsArray(header) +: rows)), Some("values"), Some(RowShape.HeaderRow))

  private def text(name: String): JsValue = JsString(name)

  private def refused(result: Either[String, Vector[JsValue]]): String = {
    result.isLeft shouldBe true
    val message = result.left.toOption.get
    SourceReadLimits.isLimitError(message) shouldBe true
    message
  }

  /** Nine different names with one `String.hashCode` ("Aa" and "BB" collide, so every mix of them does too). */
  private val sameHashNames: Vector[String] = {
    val blocks = Vector("Aa", "BB")
    val all    = for (a <- blocks; b <- blocks; c <- blocks; d <- blocks) yield a + b + c + d
    all.distinct.take(9)
  }

  "a header number" should {
    "be refused when its plain text is over the name limit, before it is written out" in {
      val message = refused(shapedOf(Vector(JsNumber(BigDecimal("1E+5000"))), Vector(JsArray(JsNumber(1)))))
      message should include("1000")
    }

    "be refused without writing it out: a 100-million-digit number costs next to nothing" in {
      val header = Vector[JsValue](JsNumber(BigDecimal("1E+100000000")))
      val (result, bytes) = AllocationProbe.onThisThread(shapedOf(header, Vector(JsArray(JsNumber(1)))))
      refused(result)
      withClue(s"allocated $bytes bytes: ") { bytes should be < 1024L * 1024L }
    }
  }

  "the column count" should {
    "be refused over 1000 columns, with few rows" in {
      val header  = (1 to 1001).map(i => text(s"c$i")).toVector
      val message = refused(shapedOf(header, Vector.fill(100)(EmptyRow)))
      message should include("1000")
      message should include("columns")
    }
  }

  "a column name" should {
    "be refused over 1000 characters" in {
      val message = refused(shapedOf(Vector(text("a"), text("b" * 1001)), Vector(JsArray(JsNumber(1), JsNumber(2)))))
      message should include("1000")
      message should include("column 2")
    }
  }

  "the cell count (columns x rows to build)" should {
    "be refused over the value budget, from empty rows" in {
      val header  = (1 to 800).map(i => text(s"c$i")).toVector
      val message = refused(shapedOf(header, Vector.fill(1000)(EmptyRow)))
      message should include(SourceReadLimits.MaxJsonValues.toString)
      message should include("row cap")
    }
  }

  "the header text (name characters x rows to build)" should {
    "be refused over the response ceiling, with few cells" in {
      val header  = (1 to 20).map(i => text(f"$i%02d" + "n" * 898)).toVector
      val message = refused(shapedOf(header, Vector.fill(1000)(EmptyRow)))
      message should include(SourceReadLimits.MaxResponseBytesCeiling.toString)
    }
  }

  "names that share one hash code" should {
    "be refused when more than eight of them are in the header" in {
      sameHashNames.map(_.hashCode).distinct.size shouldBe 1
      sameHashNames.distinct.size shouldBe 9
      refused(shapedOf(sameHashNames.map(text), Vector(EmptyRow)))
    }
  }
}
