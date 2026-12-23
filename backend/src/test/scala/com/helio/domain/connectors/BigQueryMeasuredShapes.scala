package com.helio.domain.connectors

import spray.json._

/** HEL-2218: the row shapes `BigQueryReadHeapSpec` measures on the heap and `BigQueryRowEstimateMarginSpec` guards in CI. The fixtures of the
 *  first thirteen shapes are FROZEN (the 50-column ones at 508224618, before the first reading; the HEL-2211 ones unchanged); a new shape is
 *  only ever appended. A shape is generated row by row (`rowAt`), so a guard can price 25,001 rows without holding them.
 *
 *  `Readings` are the highest retained heap, in bytes, over every `HELIO_MEASURE=1` run of that shape (`measurements.md` lists the runs). */
object BigQueryMeasuredShapes {

  /** `key` names the shape in `Readings`; `rowAt(i)` is the raw wire row `i` (1-based) of `count`. */
  final case class Shape(key: String, name: String, fields: Vector[BqField], count: Int, rowAt: Int => JsValue) {
    def rawRows: Iterator[JsValue] = (1 to count).iterator.map(rowAt)
    def rows: Vector[JsValue]      = rawRows.toVector
  }

  private def f(name: String, tpe: String, mode: String = "NULLABLE", sub: Vector[BqField] = Vector.empty) = BqField(name, tpe, mode, sub)
  private def cell(v: JsValue): JsValue = JsObject("v" -> v)
  private def rowOf(cells: JsValue*): JsValue = JsObject("f" -> JsArray(cells.map(cell).toVector))
  private def str(s: String): JsValue = JsString(s)

  private val subNames = Vector("first_name_of_item", "second_name_of_item", "third_name_of_item")
  private val record   = f("items", "RECORD", "REPEATED", subNames.map(f(_, "STRING")))

  val cols50: Vector[BqField] = (1 to 50).map(i => f(s"c$i", "STRING")).toVector
  private def wide50(key: String, name: String, rows: Int, cellOf: (Int, Int) => String): Shape =
    Shape(key, name, cols50, rows, r => rowOf((1 to 50).map(c => str(cellOf(r, c))): _*))

  /** The 50-column shapes, 25,001 rows each unless said (the row cap ceiling plus the one row a read adds to prove truncation). */
  val wideShapes: Seq[Shape] = Seq(
    wide50("S8", "S8 (50 strings of 8 chars, 25001 rows)", 25001, (r, c) => f"r$r%05d$c%02d"),
    wide50("S9", "S9 (50 strings of 9 chars, 25001 rows)", 25001, (r, c) => f"r$r%05dc$c%02d"),
    wide50("S12", "S12 (50 strings of 12 chars, 25001 rows)", 25001, (r, c) => f"row$r%05dc$c%02dx"),
    Shape("N50", "N50 (50 null strings, 25001 rows)", cols50, 25001, _ => rowOf(Vector.fill(50)(JsNull): _*)),
    Shape("NUM50", "NUM50 (25 INT64 + 25 FLOAT64, 25001 rows)", (1 to 50).map(c => f(s"c$c", if (c % 2 == 1) "INT64" else "FLOAT64")).toVector, 25001,
      r => rowOf((1 to 50).map(c => str(if (c % 2 == 1) (r * 100 + c).toString else f"$r.$c%02d")): _*)),
    wide50("L40", "L40 (50 strings of 40 chars, 5000 rows)", 5000, (r, c) => f"r$r%05dc$c%02d".padTo(40, 'x'))
  )

  /** The HEL-2211 shapes. The long-text fixture is `("t" + i) * 100000`: rows 1-9 are 200,000 characters and rows 10-40 are 300,000 (11,100,000 (9 x 200,000 + 31 x 300,000)
   *  in all), not 200,000 each as the name used to say; it is priced by the plain string rule. */
  val earlierShapes: Seq[Shape] = Seq(
    Shape("narrow", "narrow (1 short string, 20000 rows)", Vector(f("a", "STRING")), 20000, i => rowOf(str(s"v$i"))),
    Shape("wide", "wide (50 short strings, 2000 rows)", (1 to 50).map(i => f(s"c$i", "STRING")).toVector, 2000, i => rowOf((1 to 50).map(c => str(s"v$i-$c")): _*)),
    Shape("numbers", "numbers (INT64 + FLOAT64 + NUMERIC, 20000 rows)", Vector(f("i", "INT64"), f("x", "FLOAT64"), f("d", "NUMERIC")), 20000,
      i => rowOf(str(i.toString), str(s"$i.25"), str("9" * 33 + "E-38"))),
    Shape("timestamps", "timestamps (short epoch, 20000 rows)", Vector(f("t", "TIMESTAMP")), 20000, _ => rowOf(str("1.7E9"))),
    Shape("nulls", "nulls (10 NULLABLE columns, 20000 rows)", (1 to 10).map(i => f(s"c$i", "STRING")).toVector, 20000, _ => rowOf(Vector.fill(10)(JsNull): _*)),
    Shape("long text", "long text (1 string, (\"t\"+i)*100000: 9 rows of 200000 and 31 of 300000 chars, 40 rows)", Vector(f("blob", "STRING")), 40,
      i => rowOf(str(("t" + i) * 100000))),
    Shape("nested", "nested (repeated record, 20 elements, 300 rows)", Vector(record), 300,
      i => rowOf(JsArray((1 to 20).map(e => cell(JsObject("f" -> JsArray(subNames.indices.map(s => cell(str(s"r$i-$e-$s"))).toVector)))).toVector)))
  )

  /** Appended after the first readings: a non-Latin-1 cell is kept as a UTF-16 string (two bytes a character), the case the estimate prices apart. */
  val appendedShapes: Seq[Shape] = Seq(
    wide50("W8", "W8 (50 strings of 8 chars incl. U+0416, 25001 rows)", 25001, (r, c) => f"r$r%05dЖ${c % 10}%d")
  )

  val all: Seq[Shape] = wideShapes ++ earlierShapes ++ appendedShapes

  /** The highest reading of each shape over the three runs on main (508224618, `heap-run-1..3.txt`), whose output printed mebibytes to two
   *  decimals: each is the highest printed figure plus half a unit, rounded up to a byte. */
  private val MainRuns: Map[String, Long] = {
    def mib(m: Double): Long = math.ceil((m + 0.005) * 1048576.0).toLong
    Map(
      "S8" -> mib(166.05), "S9" -> mib(175.41), "S12" -> mib(175.43), "N50" -> mib(89.69), "NUM50" -> mib(185.03), "L40" -> mib(40.80),
      "narrow" -> mib(3.91), "wide" -> mib(13.27), "numbers" -> mib(10.01), "timestamps" -> mib(4.25), "nulls" -> mib(15.40),
      "long text" -> mib(10.59), "nested" -> mib(0.65)
    )
  }

  /** The highest exact reading, in bytes, of each shape over the three runs on the refitted code (`heap-impl-run-1..3.txt`). */
  private val RefitRuns: Map[String, Long] = Map(
    "S8" -> 174090568L, "S9" -> 183929360L, "S12" -> 183950216L, "N50" -> 93985656L, "NUM50" -> 194036416L, "L40" -> 42783472L,
    "narrow" -> 4094056L, "wide" -> 13962992L, "numbers" -> 10487712L, "timestamps" -> 4489848L, "nulls" -> 16101128L,
    "long text" -> 11107920L, "nested" -> 687864L, "W8" -> 183973752L
  )

  /** The highest retained heap in bytes of each shape over EVERY `HELIO_MEASURE=1` run, the runs on main included (`measurements.md` lists all six
   *  readings of each). A later run that reads higher replaces its figure here, and the guard is judged again. */
  val Readings: Map[String, Long] = (MainRuns.keySet ++ RefitRuns.keySet).map(k => k -> math.max(MainRuns.getOrElse(k, 0L), RefitRuns.getOrElse(k, 0L))).toMap
}
