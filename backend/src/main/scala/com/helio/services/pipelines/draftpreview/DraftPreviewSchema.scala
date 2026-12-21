package com.helio.services.pipelines.draftpreview

import com.helio.api.protocols.pipelines.DraftPreviewLine.DraftPreviewColumn
import com.helio.domain.engine.PipelineRowJson.Row

import java.util.{LinkedHashMap => JLinkedHashMap}
import scala.jdk.CollectionConverters._

/** HEL-1630 design.md D1: the column list of a `step` line, in first-seen order. A column's type is the one class of
 *  non-null value it holds, `null` if every value is null, and `mixed` if the values disagree. */
object DraftPreviewSchema {

  private def typeName(v: Any): String = v match {
    case null       => "null"
    case _: Int     => "int"
    case _: Long    => "long"
    case _: Double  => "double"
    case _: String  => "string"
    case _: Boolean => "boolean"
    case _          => "mixed"
  }

  def of(rows: Seq[Row]): Vector[DraftPreviewColumn] = {
    // HEL-2212: a `java.util` map (see DistinctNames): names a source chose cannot make a Scala mutable map's bucket chains long.
    val types = new JLinkedHashMap[String, String]
    rows.foreach(_.foreach { case (name, value) =>
      val seen = typeName(value)
      types.get(name) match {
        case null                                         => types.put(name, seen)
        case "null"                                       => types.put(name, seen)
        case cur if seen == "null" || seen == cur         => ()
        case _                                            => types.put(name, "mixed")
      }
    })
    types.entrySet().iterator().asScala.map(e => DraftPreviewColumn(e.getKey, e.getValue)).toVector
  }
}
