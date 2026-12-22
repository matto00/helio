package com.helio.domain.engine

import java.util.{HashMap => JHashMap}
import scala.collection.mutable.ArrayBuffer

/** HEL-2212 D8a: each distinct name of a schema's column list with the place of its first appearance, built once per page of rows (a `java.util` map: see
 *  [[DistinctNames]] for why), so a row is ordered by looking up its OWN fields, never by searching the schema's names. */
final class ColumnPositions(schemaNames: Iterable[String]) {

  private val index = new JHashMap[String, Integer]
  schemaNames.foreach(n => if (!index.containsKey(n)) index.put(n, Integer.valueOf(index.size)))

  def contains(name: String): Boolean = index.containsKey(name)

  /** `fields` ordered by the schema: the fields whose name the schema has, in the schema's order, then every other field in ascending code-unit order of its name. */
  def order[V](fields: Iterable[(String, V)]): Vector[(String, V)] = {
    val named  = ArrayBuffer.empty[(Int, (String, V))]
    val extras = ArrayBuffer.empty[(String, V)]
    fields.foreach { field =>
      val place = index.get(field._1)
      if (place != null) named += ((place.intValue, field)) else extras += field
    }
    named.sortBy(_._1).iterator.map(_._2).toVector ++ extras.sortBy(_._1)(Ordering.String)
  }
}
