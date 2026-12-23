package com.helio.services.pipelines

import com.helio.domain.engine.{ColumnPositions, DistinctNames, LinkedNameMap}
import spray.json.{JsObject, JsValue}

import java.util.{HashSet => JHashSet}
import scala.jdk.CollectionConverters._

/** HEL-1705 H: the one rule that orders a stored row's keys on every rows read path. `node_snapshots.data` and
 *  `node_payload_history.rows` are JSONB and spray-json parses an object into a `TreeMap`, so a parsed row's keys are
 *  alphabetical, never the Output's order. A row is rewritten as an insertion-ordered (`LinkedNameMap`-backed) `JsObject` (which `compactPrint`
 *  iterates in insertion order): the Output's schema names the row has, then every other key in ascending code-point order.
 *  `columns` follows the same rule over a whole page.
 *
 *  HEL-2212: a page builds the schema's name-to-position map once ([[ColumnPositions]]) and each row looks up its own fields in it, so a row costs its own size,
 *  not the schema's; the other name collections are `java.util` ones (see [[DistinctNames]]). */
object RowColumnOrder {

  /** String order is UTF-16 code unit order in Scala; the client compares the same way, so the two never disagree. */
  private val codePointOrder: Ordering[String] = Ordering.String

  def orderRow(schemaNames: Vector[String], row: JsObject): JsObject = orderWith(new ColumnPositions(schemaNames), row)

  private def orderWith(positions: ColumnPositions, row: JsObject): JsObject =
    JsObject(LinkedNameMap.from[String, JsValue](positions.order(row.fields))) // HEL-2234: same insertion order as the `VectorMap` it replaces, built in one pass for same-hash names

  /** The schema names present in at least one row (every schema name when there are no rows), then the other keys seen. */
  def columns(schemaNames: Vector[String], rows: Iterable[JsObject]): Vector[String] =
    if (rows.isEmpty) DistinctNames.of(schemaNames)
    else {
      val seen = new JHashSet[String]
      rows.foreach(_.fields.keysIterator.foreach(k => seen.add(k)))
      val positions = new ColumnPositions(schemaNames)
      DistinctNames.of(schemaNames).filter(n => seen.contains(n)) ++ seen.asScala.iterator.filterNot(positions.contains).toVector.sorted(codePointOrder)
    }

  def order(schemaNames: Vector[String], rows: Vector[JsObject]): (Vector[JsObject], Vector[String]) = {
    val positions = new ColumnPositions(schemaNames)
    (rows.map(orderWith(positions, _)), columns(schemaNames, rows))
  }
}
