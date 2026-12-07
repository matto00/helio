package com.helio.testsupport

import scala.collection.mutable.ArrayBuffer

/** One counted JDBC execute: the pool that ran it and the SQL text it was prepared or executed with
 *  (`""` when the proxy never saw the text). */
final case class Observed(pool: String, sql: String) {
  def label: String = s"$pool:${StatementLabel.of(sql)}"
}

/** HEL-2003: names a statement from the SQL text actually executed, so a statement cap can be a list of
 *  named statements instead of a bare number. Labels are statement kind plus leading table (or function),
 *  with double quotes, schema qualifiers and aliases stripped (Slick writes `select x2."id" from "outputs" x2`),
 *  so formatting or alias changes never move a label. */
object StatementLabel {
  private val From     = """\bfrom\s+([^\s(,;)]+)""".r
  private val Into     = """^insert\s+into\s+([^\s(,;]+)""".r
  private val Update   = """^update\s+(?:only\s+)?([^\s(,;]+)""".r
  private val Func     = """^select\s+([a-z_][a-z0-9_]*)\s*\(""".r
  private val PrefixLen = 60

  private def table(raw: String): String = raw.replace("\"", "").split('.').last

  def of(sql: String): String = {
    val s = sql.replaceAll("\\s+", " ").trim.toLowerCase
    if (s.isEmpty) "<unknown>"
    else if (s.startsWith("insert")) Into.findFirstMatchIn(s).map(m => s"insert ${table(m.group(1))}").getOrElse(other(s))
    else if (s.startsWith("update")) Update.findFirstMatchIn(s).map(m => s"update ${table(m.group(1))}").getOrElse(other(s))
    else if (s.startsWith("delete")) From.findFirstMatchIn(s).map(m => s"delete ${table(m.group(1))}").getOrElse(other(s))
    else if (s.startsWith("with")) From.findFirstMatchIn(s).map(m => s"with ${table(m.group(1))}").getOrElse(other(s))
    else if (s.startsWith("select")) {
      From.findFirstMatchIn(s).map(m => s"select ${table(m.group(1))}(${projection(s)})")
        .orElse(Func.findFirstMatchIn(s).map(_.group(1)))
        .getOrElse(other(s))
    } else other(s)
  }

  /** What a select projects, so two reads of one table stay distinguishable: the leading function of a single
   *  item (`min`, `count`, `exists`), else the (alias-stripped) column names when there are at most three,
   *  else `row` (a whole-row read, so adding a column to a table never moves a label). */
  private def projection(s: String): String = {
    val body = s.stripPrefix("select").trim.stripPrefix("distinct ").trim
    val items   = Vector.newBuilder[String]
    val cur     = new StringBuilder
    var depth   = 0
    var i       = 0
    var stopped = false
    while (i < body.length && !stopped) {
      val c = body.charAt(i)
      if (c == '(') depth += 1
      if (c == ')') depth -= 1
      if (depth == 0 && body.startsWith(" from ", i)) stopped = true
      else if (depth == 0 && c == ',') { items += cur.toString; cur.clear() }
      else cur.append(c)
      i += 1
    }
    items += cur.toString
    val names = items.result().map(_.trim).map { item =>
      Func.findFirstMatchIn(s"select $item").map(_.group(1))
        .getOrElse(item.replace("\"", "").replaceAll("\\s+as\\s+.*$", "").split('.').last.trim)
    }
    if (names.size > 3) "row" else names.mkString(",")
  }

  private def other(s: String): String = s"other: ${s.take(PrefixLen)}"

  /** Problems naming each statement not covered by `expected` (always) and, when `exact`, each expected
   *  statement that never ran. Multiset semantics: a repeated label needs a repeated expectation. */
  def problems(observed: Seq[Observed], expected: Seq[String], exact: Boolean): Seq[String] = {
    val remaining = ArrayBuffer.from(expected)
    val unexpected = observed.filter { o =>
      val i = remaining.indexOf(o.label)
      if (i >= 0) { remaining.remove(i); false } else true
    }.map(o => s"unexpected statement ${o.label} (SQL: ${o.sql.replaceAll("\\s+", " ").trim.take(160)})")
    val missing = if (exact) remaining.toSeq.map(l => s"missing expected statement $l (it no longer runs)") else Nil
    unexpected ++ missing
  }
}
