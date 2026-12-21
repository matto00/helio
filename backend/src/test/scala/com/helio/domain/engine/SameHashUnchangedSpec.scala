package com.helio.domain.engine

import com.helio.api.protocols.pipelines.DraftPreviewLine.DraftPreviewColumn
import com.helio.domain.history.OutputSummaryReducer
import com.helio.domain.insights.{InsightContextBuilder, InsightHead, InsightInputs, InsightLimits}
import com.helio.domain.model.OutputKind
import com.helio.domain.steps.JoinColumnNaming
import com.helio.services.pipelines.RowColumnOrder
import com.helio.services.pipelines.draftpreview.DraftPreviewSchema
import com.helio.testsupport.{InferenceResults, LegacyFlattening}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import java.time.Instant
import scala.collection.immutable.VectorMap
import scala.collection.mutable
import scala.util.Random

/** HEL-2212 task 3.1: what changed in HEL-2212 gives exactly what the code it replaced gave, on seeded generated input. Each `old` below is the replaced code, kept
 *  here verbatim as the reference (rows x names classification is `LegacyFlattening`). */
class SameHashUnchangedSpec extends AnyWordSpec with Matchers {

  private val pool: Vector[String] = Vector("a", "b", "c", "id", "name", "a.b", "", "x y", "Z", "z", "\u0000", "Ångström", "中文") ++ (1 to 12).map(i => s"k$i")
  private def pick(r: Random): String = pool(r.nextInt(pool.size))

  // ---- classification and the computed hash ----

  /** Rows that share no name (each has its own parent and fields), plus map-like and ordinary ones. */
  private def batch(seed: Long): Vector[JsObject] = {
    val r = new Random(seed)
    val disjoint = (0 until r.nextInt(30)).map { i =>
      JsObject(s"own$i" -> JsObject((0 until r.nextInt(4)).map(j => s"f${i}_$j" -> (JsNumber(j): JsValue)).toMap), s"leaf$i" -> JsNumber(i))
    }
    val mapLike = (0 until r.nextInt(8)).map(i => JsObject("byId" -> JsObject(s"id$i" -> JsObject("x" -> JsNumber(i)))))
    val shared  = (0 until 1 + r.nextInt(5)).map(_ => JsObject(pick(r) -> JsObject(pick(r) -> JsObject(pick(r) -> JsNumber(1)), pick(r) -> JsNumber(2)), pick(r) -> JsNull))
    r.shuffle(disjoint ++ mapLike ++ shared).toVector
  }

  "detectMapPaths" should {
    "classify as rows x names did, on rows with disjoint names and on map-like batches" in {
      (1L to 300L).foreach { seed =>
        val rows = batch(seed)
        withClue(s"seed $seed: ")(InferenceResults.unwrap(JsonFlattener.detectMapPaths(rows)) shouldBe LegacyFlattening.detectMapPaths(rows))
      }
    }
  }

  "The computed hash of a nested name" should {
    "equal the hash code of the name built from its parts, for generated paths (empty and dotted keys, a parent whose own hash code is 0)" in {
      "\u0000".hashCode shouldBe 0
      def check(prefix: String, prefixHash: Int, key: String): Unit = {
        val full = if (prefix.isEmpty) key else s"$prefix.$key"
        JsonFlattener.hashOfName(prefix.isEmpty, prefixHash, key) shouldBe full.hashCode
      }
      val r = new Random(42L)
      (1 to 3000).foreach { _ =>
        var prefix = ""
        (0 until 1 + r.nextInt(4)).foreach { _ =>
          val key = pick(r)
          check(prefix, prefix.hashCode, key)
          prefix = if (prefix.isEmpty) key else s"$prefix.$key"
        }
      }
      check("\u0000", 0, "x") // a non-empty parent with hash code 0 still gets its dot
      check("", 0, "x")       // an empty parent does not
      check("", 0, "")
    }
  }

  // ---- row and column order ----

  private def oldOrderRow(schemaNames: Vector[String], row: JsObject): JsObject = {
    val fields = row.fields
    val inSchema: Vector[(String, JsValue)] = schemaNames.distinct.flatMap(n => fields.get(n).map(n -> _))
    val named  = schemaNames.toSet
    val extras = fields.keys.filterNot(named.contains).toVector.sorted(Ordering.String).map(k => k -> fields(k))
    JsObject(VectorMap((inSchema ++ extras): _*))
  }

  private def oldColumns(schemaNames: Vector[String], rows: Iterable[JsObject]): Vector[String] =
    if (rows.isEmpty) schemaNames.distinct
    else {
      val seen  = rows.iterator.flatMap(_.fields.keysIterator).toSet
      val named = schemaNames.toSet
      schemaNames.distinct.filter(seen.contains) ++ seen.filterNot(named.contains).toVector.sorted(Ordering.String)
    }

  private def randomRow(r: Random): JsObject = JsObject((0 until r.nextInt(8)).map(_ => pick(r) -> (JsNumber(r.nextInt(5)): JsValue)).toMap)

  "RowColumnOrder" should {
    "order rows and columns as before: duplicate schema names, missing and extra keys, no rows" in {
      val r = new Random(7L)
      (1 to 400).foreach { _ =>
        val schema = Vector.fill(r.nextInt(12))(pick(r))
        val rows   = Vector.fill(r.nextInt(5))(randomRow(r))
        rows.foreach(row => RowColumnOrder.orderRow(schema, row).compactPrint shouldBe oldOrderRow(schema, row).compactPrint)
        val (ordered, columns) = RowColumnOrder.order(schema, rows)
        ordered.map(_.compactPrint) shouldBe rows.map(row => oldOrderRow(schema, row).compactPrint)
        columns shouldBe oldColumns(schema, rows)
      }
    }
  }

  // ---- draft preview columns ----

  private def oldDraftColumns(rows: Seq[Map[String, Any]]): Vector[DraftPreviewColumn] = {
    def typeName(v: Any): String = v match {
      case null => "null"; case _: Int => "int"; case _: Long => "long"; case _: Double => "double"; case _: String => "string"; case _: Boolean => "boolean"; case _ => "mixed"
    }
    val types = mutable.LinkedHashMap.empty[String, String]
    rows.foreach(_.foreach { case (name, value) =>
      val seen = typeName(value)
      types.get(name) match {
        case None                                       => types(name) = seen
        case Some("null")                               => types(name) = seen
        case Some(cur) if seen == "null" || seen == cur => ()
        case Some(_)                                    => types(name) = "mixed"
      }
    })
    types.iterator.map { case (name, t) => DraftPreviewColumn(name, t) }.toVector
  }

  "DraftPreviewSchema.of" should {
    "give the columns and types as before, in first-seen order" in {
      val r      = new Random(11L)
      val values = Vector[Any](null, 1, 2L, 1.5, "s", true, Vector(1))
      (1 to 300).foreach { _ =>
        val rows = Vector.fill(r.nextInt(6))(Vector.fill(r.nextInt(7))(pick(r) -> values(r.nextInt(values.size))).toMap)
        DraftPreviewSchema.of(rows) shouldBe oldDraftColumns(rows)
      }
    }
  }

  // ---- join column naming and DistinctNames ----

  private def oldResolve(leftCols: Iterable[String], rightCols: Iterable[String], droppedKey: Option[String]): Map[String, String] = {
    val left        = leftCols.toSet
    val right       = rightCols.toVector.distinct
    val kept        = right.filterNot(c => droppedKey.contains(c) && left.contains(c))
    val untouched   = kept.filterNot(left.contains)
    val colliding   = kept.filter(left.contains).sorted
    val initialTaken: Set[String] = left ++ untouched
    val (renames, _) = colliding.foldLeft((Map.empty[String, String], initialTaken)) { case ((acc, taken), col) =>
      val candidates = Iterator.single(JoinColumnNaming.Prefix + col) ++ Iterator.from(2).map(n => s"${JoinColumnNaming.Prefix}${col}_$n")
      val chosen     = candidates.find(!taken.contains(_)).get
      (acc + (col -> chosen), taken + chosen)
    }
    untouched.map(c => c -> c).toMap ++ renames
  }

  "JoinColumnNaming.resolveWithKey and DistinctNames" should {
    "name the join's columns as before, and keep names once each in first-seen order" in {
      val r = new Random(5L)
      (1 to 400).foreach { _ =>
        val left  = Vector.fill(r.nextInt(10))(pick(r))
        val right = Vector.fill(r.nextInt(14))(pick(r))
        val key   = if (r.nextBoolean()) Some(pick(r)) else None
        JoinColumnNaming.resolveWithKey(left, right, key) shouldBe oldResolve(left, right, key)
        DistinctNames.of(right) shouldBe right.distinct
      }
    }
  }

  // ---- the run summary ----

  private def oldColumns(rows: Vector[JsObject]): (JsObject, Boolean) = {
    import com.helio.domain.history.JsSemantics.{coerceNumber, jsTrim}
    val names = rows.iterator.flatMap(_.fields.keysIterator).toSet.toVector.sorted
    val numeric = names.flatMap { name =>
      val cells = rows.flatMap(_.fields.get(name)).filter {
        case JsNull      => false
        case JsString(s) => jsTrim(s).nonEmpty
        case _           => true
      }
      val coerced = cells.flatMap(coerceNumber)
      if (coerced.isEmpty || coerced.size != cells.size) None
      else Some(name -> JsObject(
        "count" -> JsNumber(coerced.size),
        "sum"   -> JsNumber(coerced.foldLeft(0.0)(_ + _)),
        "min"   -> JsNumber(coerced.min),
        "max"   -> JsNumber(coerced.max)
      ))
    }
    (JsObject(numeric.take(OutputSummaryReducer.MaxColumns).toMap), numeric.size > OutputSummaryReducer.MaxColumns)
  }

  "OutputSummaryReducer.summarize" should {
    "give the column stats as before: numeric strings, blanks, nulls, mixed columns, negative zero, order-dependent sums, more than MaxColumns" in {
      val r      = new Random(3L)
      val cells  = Vector[JsValue](JsNumber(1), JsNumber(0.1), JsNumber(0.2), JsNumber(-0.0), JsNumber(-3.5), JsString("4"), JsString(" 5.5 "), JsString(""), JsString("  "), JsString("x"), JsNull, JsBoolean(true), JsNumber(1e15))
      val names  = (1 to 45).map(i => s"col$i") ++ Vector("a", "b")
      (1 to 300).foreach { _ =>
        val rows = Vector.fill(r.nextInt(12))(JsObject(names.filter(_ => r.nextInt(3) == 0).map(n => n -> cells(r.nextInt(cells.size))).toMap))
        val summary = OutputSummaryReducer.summarize(rows, OutputKind.Table, JsObject())
        val (columns, truncated) = oldColumns(rows)
        summary.fields("columns").compactPrint shouldBe columns.compactPrint
        summary.fields("columnsTruncated") shouldBe JsBoolean(truncated)
      }
    }
  }

  // ---- the insight pack's row order (evaluation 1, request 2) ----

  "InsightContextBuilder.pack" should {
    "order every head row's cells, and so number its citations, as the replaced rule did: the columns the row has, then its other keys sorted" in {
      val limits = InsightLimits(maxCellChars = 20)
      val long   = (1 to 4).map(i => s"L${i}_" + "n" * 30).toVector // longer than maxCellChars; the first 20 characters stay distinct
      val names  = (1 to 14).map(i => s"col$i").toVector ++ long ++ Vector("a", "b", "", "Z", "z", "x y")
      def trunc(s: String): String = if (s.length > limits.maxCellChars) s.substring(0, limits.maxCellChars) else s
      (1L to 200L).foreach { seed =>
        val r       = new Random(seed)
        val columns = r.shuffle(names).take(r.nextInt(names.size + 1))
        val rows = Vector.fill(1 + r.nextInt(6)) {
          JsObject(r.shuffle(names).take(r.nextInt(names.size + 1)).map { n =>
            val cell: JsValue = if (r.nextBoolean()) JsNumber(r.nextInt(1000) / 4.0) else JsString("t" + r.nextInt(9))
            n -> cell
          }.toMap)
        }
        val keep = 1 + r.nextInt(rows.size)
        val head = InsightHead("o1", Instant.parse("2026-01-01T00:00:00Z"), columns, rows)
        val pack = InsightContextBuilder.pack(InsightInputs(Some(head), Vector.empty, Vector.empty), keep, limits)
        val jsonRows = pack.json.fields("head").asJsObject.fields("rows").asInstanceOf[JsArray].elements.map(_.asJsObject.fields("data").asJsObject)
        jsonRows should have size keep.toLong

        // the replaced rule: the columns the row has, in column order, then the other keys, sorted
        val expectedOrder = rows.take(keep).map(row => columns.filter(row.fields.contains) ++ row.fields.keys.filterNot(columns.contains).toVector.sorted)
        // citations in visiting order: the head's own two, then per row its rank and then its numeric cells in the row's order
        val expectedCited = rows.take(keep).zip(expectedOrder).flatMap { case (row, order) =>
          "rank" +: order.filter(k => row.fields(k).isInstanceOf[JsNumber]).map(trunc)
        }
        withClue(s"seed $seed: ")(pack.citations.map(_.field).drop(2) shouldBe expectedCited)
        pack.citations.zipWithIndex.foreach { case (c, i) => c.id shouldBe s"c${i + 1}" }

        rows.take(keep).zip(jsonRows).zip(expectedOrder).foreach { case ((row, data), order) =>
          withClue(s"seed $seed: ")(data.fields.keySet shouldBe order.map(trunc).toSet)
          order.foreach { k =>
            row.fields(k) match {
              case JsNumber(n) => data.fields(trunc(k)).asJsObject.fields("v") shouldBe JsNumber(n)
              case JsString(s) => data.fields(trunc(k)) shouldBe JsString(s)
              case _           => fail("unexpected cell")
            }
          }
        }
      }
    }
  }
}
