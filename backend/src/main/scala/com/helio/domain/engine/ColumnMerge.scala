package com.helio.domain.engine

import com.helio.domain.model.{DataFieldType, StoredShape}

import scala.collection.immutable.{TreeMap, TreeSet}

/** HEL-606 design D4: the one column list of a source that adds deliveries. It only grows, and every accepted list stays one a run can read.
 *  Names are a sender's, so they are only ever held in sorted collections. */
object ColumnMerge {

  val MaxColumns: Int      = 1000
  val MaxNameChars: Long   = SchemaReadLimits.OrdinaryLists.MaxNameChars
  val MaxPaths: Int        = 10000
  val MaxPathChars: Long   = 640000L

  private val StartAgain = "switching the source to replace starts its columns again at the next delivery"

  val TooManyColumnsMessage: String =
    s"The source's deliveries together would have more than $MaxColumns columns. Objects keyed by ids make one column per key when they " +
      "arrive one at a time: send them as rows instead, or create a new source and send several of them in one delivery first, or give it " +
      s"a row path below them; $StartAgain"
  val NamesTooLongMessage: String =
    s"The source's column names would together be more than $MaxNameChars characters; send shorter names or fewer fields; $StartAgain"
  val SameHashMessage: String =
    s"Too many field names share one hash code (more than ${SourceReadLimits.MaxSameHashNames}); rename some fields"
  val TooManyPathsMessage: String =
    s"The source would have to keep the shape of more than $MaxPaths nested objects, or of names over $MaxPathChars characters; send fewer " +
      s"distinct nested objects; $StartAgain"

  /** A column list and the names in it that have only been null. */
  final case class Columns(fields: Vector[SchemaField], untyped: TreeSet[String])

  /** `stored` covers rows the source holds. A column absent on one side is nullable; an untyped one takes the other side's type; two types
   *  join as within one delivery, and any other pair becomes string. */
  def merge(stored: Columns, incoming: Columns): Columns = {
    def byName(c: Columns) = TreeMap.from(c.fields.map(f => f.name -> f))
    val old = byName(stored)
    val now = byName(incoming)
    var untyped = TreeSet.empty[String]
    val fields = (old.keySet ++ now.keySet).toVector.map { name =>
      (old.get(name), now.get(name)) match {
        case (Some(a), Some(b)) =>
          val (aUntyped, bUntyped) = (stored.untyped(name), incoming.untyped(name))
          val fieldType =
            if (aUntyped && bUntyped) { untyped += name; a.`type` }
            else if (aUntyped) b.`type`
            else if (bUntyped) a.`type`
            else joined(a.`type`, b.`type`)
          val nullable = if (a.nullable.contains(true) || b.nullable.contains(true)) Some(true) else a.nullable
          SchemaField(name, fieldType, nullable)
        case (only, other) =>
          if (only.fold(incoming.untyped(name))(_ => stored.untyped(name))) untyped += name
          only.orElse(other).get.copy(nullable = Some(true))
      }
    }
    Columns(fields, untyped)
  }

  private def joined(a: String, b: String): String = {
    val both = for {
      x <- DataFieldType.fromString(a)
      y <- DataFieldType.fromString(b)
      j <- SchemaInferenceEngine.join(x, y)
    } yield DataFieldType.asString(j)
    both.getOrElse(DataFieldType.asString(DataFieldType.StringType))
  }

  /** Why a source with these columns and recorded paths could not be added to, if it could not. */
  def violation(fields: Vector[SchemaField], shape: StoredShape): Option[String] = {
    val paths = shape.structPaths.size + shape.mapPaths.size
    def pathChars = (shape.structPaths.iterator ++ shape.mapPaths.iterator).map(_.length.toLong).sum
    if (fields.size > MaxColumns) Some(TooManyColumnsMessage)
    else if (fields.iterator.map(_.name.length.toLong).sum > MaxNameChars) Some(NamesTooLongMessage)
    else if (SourceReadLimits.tooManySameHash(fields.map(_.name))) Some(SameHashMessage)
    else if (paths > MaxPaths || pathChars > MaxPathChars) Some(TooManyPathsMessage)
    else None
  }
}
