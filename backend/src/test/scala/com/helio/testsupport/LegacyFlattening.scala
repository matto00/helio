package com.helio.testsupport

import spray.json._

import scala.collection.{immutable, mutable}

/** The flattening and display-name code as it was before HEL-2205 (no bound, `ListMap` dedupe, per-character `splitCamel`), kept so a spec can prove the
 *  bounded code gives the same output on every input it admits. Copied verbatim except for the names. */
object LegacyFlattening {

  private val MaxDepth: Int                         = 10
  private val MapCoverageThreshold: Double          = 0.25
  private val MinObjectRowsForMapClassification: Int = 2

  def detectMapPaths(objects: Seq[JsObject]): Set[String] = {
    val mapPaths = mutable.Set.empty[String]

    def classify(rowsAtLevel: Seq[JsObject], prefix: String, depth: Int): Unit = {
      if (rowsAtLevel.isEmpty || depth >= MaxDepth - 1) return
      val keys = rowsAtLevel.flatMap(_.fields.keySet).toSet
      keys.foreach { key =>
        val fullPath    = if (prefix.isEmpty) key else s"$prefix.$key"
        val presentRows = rowsAtLevel.flatMap(_.fields.get(key).collect { case o: JsObject => o })
        if (presentRows.nonEmpty) {
          val isMap =
            presentRows.size >= MinObjectRowsForMapClassification && {
              val union = presentRows.flatMap(_.fields.keySet).toSet
              val coverage =
                if (union.isEmpty) 1.0
                else presentRows.map(r => r.fields.keySet.size.toDouble / union.size).sum / presentRows.size
              val intersection = presentRows.map(_.fields.keySet).reduce(_ intersect _)
              coverage < MapCoverageThreshold && intersection.isEmpty
            }
          if (isMap) mapPaths += fullPath
          else classify(presentRows, fullPath, depth + 1)
        }
      }
    }

    classify(objects, prefix = "", depth = 0)
    mapPaths.toSet
  }

  def leaves(obj: JsObject, mapPaths: Set[String]): Seq[(String, JsValue)] = {
    val deduped = walk(obj, prefix = "", depth = 0, mapPaths).foldLeft(immutable.ListMap.empty[String, JsValue]) {
      case (acc, (path, value)) => acc.updated(path, value)
    }
    deduped.toSeq.sortBy(_._1)
  }

  private def walk(obj: JsObject, prefix: String, depth: Int, mapPaths: Set[String]): Seq[(String, JsValue)] =
    obj.fields.toSeq.flatMap { case (key, value) =>
      val fullKey = if (prefix.isEmpty) key else s"$prefix.$key"
      value match {
        case nested: JsObject if depth < MaxDepth - 1 && !mapPaths.contains(fullKey) => walk(nested, fullKey, depth + 1, mapPaths)
        case _                                                                      => Seq(fullKey -> value)
      }
    }

  def displayName(name: String): String = {
    val parts = name
      .split('.')
      .flatMap(_.split('_'))
      .flatMap(splitCamel)
    parts.map(_.toLowerCase.capitalize).mkString(" ")
  }

  private def splitCamel(s: String): Seq[String] =
    s.foldLeft(Vector.empty[String]) { (acc, ch) =>
      if (ch.isUpper && acc.nonEmpty) acc :+ ch.toString
      else if (acc.isEmpty) Vector(ch.toString)
      else acc.init :+ (acc.last + ch)
    }
}
