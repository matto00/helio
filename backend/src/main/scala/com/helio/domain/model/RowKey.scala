package com.helio.domain.model

import spray.json._

/** HEL-609 D1: which of two rows with one key is kept. */
sealed abstract class RowKeep(val wire: String)

object RowKeep {
  case object First extends RowKeep("first")
  case object Last  extends RowKeep("last")

  val all: Vector[RowKeep] = Vector(First, Last)
}

/** HEL-609 D1: the columns, as flattened, that say which rows are the same, and which of them is kept. */
final case class RowKey(columns: Vector[String], keep: RowKeep)

object RowKey {
  val MaxColumns: Int   = 10
  val MaxNameChars: Int = 1000

  private val ShapeMessage   = "rowKey must be an object with columns and keep"
  private val ColumnsMessage =
    s"rowKey.columns must be 1 to $MaxColumns different column names of 1 to $MaxNameChars characters"
  private val KeepMessage = """rowKey.keep must be "first" or "last""""

  /** Fixed messages: none quotes a value. The columns need not exist yet. */
  def fromJson(value: JsValue): Either[String, RowKey] = value match {
    case JsObject(fields) if fields.keySet.subsetOf(Set("columns", "keep")) =>
      for {
        columns <- columnsOf(fields.get("columns"))
        keep    <- fields.get("keep").collect { case JsString(s) => s }.flatMap(s => RowKeep.all.find(_.wire == s)).toRight(KeepMessage)
      } yield RowKey(columns, keep)
    case _ => Left(ShapeMessage)
  }

  private def columnsOf(value: Option[JsValue]): Either[String, Vector[String]] = {
    val names = value match {
      case Some(JsArray(es)) if es.size >= 1 && es.size <= MaxColumns => es.collect { case JsString(s) => s }
      case _                                                          => Vector.empty
    }
    val given = value.collect { case JsArray(es) => es.size }.getOrElse(0)
    Either.cond(
      names.nonEmpty && names.size == given && names.distinct.size == names.size &&
        names.forall(n => n.nonEmpty && n.length <= MaxNameChars && StorableJson.storableText(n)),
      names,
      ColumnsMessage
    )
  }

  def toJson(key: RowKey): JsObject =
    JsObject("columns" -> JsArray(key.columns.map(JsString(_))), "keep" -> JsString(key.keep.wire))
}
