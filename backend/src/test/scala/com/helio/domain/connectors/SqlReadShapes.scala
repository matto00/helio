package com.helio.domain.connectors

/** HEL-1963 design D6: the deterministic measured shapes, each one SQL statement over `generate_series` with no `random()`, so a shape is
 *  the same table on every run. Every statement has an `ORDER BY` so the identity digest is stable. */
object SqlReadShapes {

  final case class Shape(name: String, query: String, rowCap: Int, admitted: Boolean)

  private def cols(n: Int)(f: Int => String): String = (0 until n).map(f).mkString(", ")

  private val Cap = 25001

  private def text(name: String, rows: Int, expr: String): String =
    s"select g as id, $expr as $name from generate_series(1, $rows) g order by g"

  val W1 = Shape("W1 25001 x text 64KiB", text("t", Cap, "repeat(md5(g::text), 2048)"), Cap, admitted = false)
  val W2 = Shape(
    "W2 25001 x 10 text 2KiB",
    s"select g as id, ${cols(10)(c => s"repeat(md5(g::text || '$c'), 64) as c$c")} from generate_series(1, $Cap) g order by g",
    Cap, admitted = false)
  val W3 = Shape("W3 1 row text 100MiB", "select 1 as id, repeat(md5('w3'), 3276800) as t", 10, admitted = false)
  val W4 = Shape("W4 1001 x bytea 1MiB", text("b", 1001, "decode(repeat(md5(g::text), 65536), 'hex')"), 1001, admitted = false)
  val W5 = Shape("W5 25001 x jsonb 8KiB", text("j", Cap, "jsonb_build_object('d', repeat(md5(g::text), 256))"), Cap, admitted = false)
  val W6 = Shape("W6 500 x text 70KiB", text("t", 500, "repeat(md5(g::text), 2240)"), 500, admitted = false)

  val R1 = Shape(
    "R1 25001 x 10 cols x 20 chars",
    s"select ${cols(10)(c => s"left(md5(g::text || '$c'), 20) as c$c")} from generate_series(1, $Cap) g order by g",
    Cap, admitted = true)
  val R2 = Shape(
    "R2 25001 x 20 wide business cols",
    "select g as id, g % 97 as a, g % 13 as b, g * 7 as c, " +
      "(g * 1.25)::numeric(12,2) as n1, (g * 0.5)::numeric(12,2) as n2, (g % 1000 * 3.5)::numeric(12,2) as n3, (g / 3.0)::double precision as d1, " +
      "(g % 2 = 0) as f1, (g % 3 = 0) as f2, (g % 5 = 0) as f3, " +
      "(timestamp '2020-01-01' + g * interval '1 minute') as t1, (timestamp '2021-01-01' + g * interval '1 hour') as t2, (date '2019-01-01' + g % 1000) as t3, " +
      "left(md5(g::text || 's1'), 12) as s1, left(md5(g::text || 's2'), 10) as s2, left(md5(g::text || 's3'), 14) as s3, " +
      "left(md5(g::text || 's4'), 8) as s4, left(md5(g::text || 's5'), 16) as s5, " +
      "repeat(md5(g::text), 6) as m1, repeat(md5(g::text || 'm'), 6) as m2 " +
      s"from generate_series(1, $Cap) g order by g",
    Cap, admitted = true)
  val R3 = Shape(
    "R3 25001 x 3 cols incl 1KiB text",
    s"select g as id, left(md5(g::text), 20) as name, repeat(md5(g::text || 'd'), 32) as descr from generate_series(1, $Cap) g order by g",
    Cap, admitted = true)
  val R4 = Shape(
    "R4 1000 x 30 mixed cols",
    s"select ${cols(10)(c => s"g + $c as i$c")}, ${cols(10)(c => s"(g * 1.5 + $c)::numeric(10,2) as n$c")}, " +
      s"${cols(10)(c => s"left(md5(g::text || '$c'), 30) as s$c")} from generate_series(1, 1000) g order by g",
    1000, admitted = true)
  val R5 = Shape("R5 25001 x json 2KiB", text("j", Cap, "json_build_object('d', repeat(md5(g::text), 64))"), Cap, admitted = true)
  val R6 = Shape("R6 5000 x text 6-12KiB growing", text("t", 5000, "repeat(md5(g::text), 192 + g * 192 / 5000)"), 5000, admitted = true)
  val R7 = Shape(
    "R7 100 x 100B then 5900 x 8KiB",
    text("t", 6000, "case when g <= 100 then repeat(md5(g::text), 3) else repeat(md5(g::text), 256) end"), 6000, admitted = true)
  val R8 = Shape("R8 2000 x jsonb 32KiB", text("j", 2000, "jsonb_build_object('d', repeat(md5(g::text), 1024))"), 2000, admitted = true)

  /** B1: char-dominated, sized from the (provisional) estimate to land just under the budget at 25,000 rows. */
  def b1(charsPerRow: Int, rows: Int = 25000): Shape =
    Shape(s"B1 $rows x text ${charsPerRow}c", text("t", rows, s"left(repeat(md5(g::text), ${charsPerRow / 32 + 1}), $charsPerRow)"), rows, admitted = true)

  /** The MariaDB (MySQL dialect) counterpart of B1, over the `seq` engine (task 1.3). */
  def mariaB1(charsPerRow: Int, rows: Int = 25000): Shape =
    Shape(s"MB1 $rows x text ${charsPerRow}c", s"select seq as id, left(repeat(md5(seq), ${charsPerRow / 32 + 1}), $charsPerRow) as t from seq_1_to_$rows order by seq", rows, admitted = true)

  /** B2: overhead-dominated, `numeric` columns plus a few short text columns. */
  def b2(numericCols: Int, rows: Int = 25000): Shape =
    Shape(
      s"B2 $rows x $numericCols numeric + 4 short text",
      s"select ${cols(numericCols)(c => s"(g * 1.5 + $c)::numeric(12,2) as n$c")}, ${cols(4)(c => s"left(md5(g::text || '$c'), 6) as s$c")} " +
        s"from generate_series(1, $rows) g order by g",
      rows, admitted = true)

  val worst: Vector[Shape]     = Vector(W1, W2, W3, W4, W5, W6)
  val realistic: Vector[Shape] = Vector(R1, R2, R3, R4, R5, R6, R7, R8)
  val all: Vector[Shape]       = worst ++ realistic
  def byName(id: String): Option[Shape] = all.find(_.name.startsWith(id + " "))
}
