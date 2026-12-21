package com.helio.services.sources.formats

/** The formats an object's bytes can be parsed as (HEL-578 D2). */
sealed abstract class ObjectFormat(val name: String, val label: String)

object ObjectFormat {
  case object Csv     extends ObjectFormat("csv", "CSV")
  case object Json    extends ObjectFormat("json", "JSON")
  case object Ndjson  extends ObjectFormat("ndjson", "NDJSON")
  case object Parquet extends ObjectFormat("parquet", "Parquet")

  private val SupportedNames = "csv, json, ndjson, parquet"

  private val ByExtension: Map[String, ObjectFormat] =
    Map("csv" -> Csv, "json" -> Json, "ndjson" -> Ndjson, "jsonl" -> Ndjson, "parquet" -> Parquet)

  private val ByName: Map[String, ObjectFormat] = Map("csv" -> Csv, "json" -> Json, "ndjson" -> Ndjson, "parquet" -> Parquet)

  /** The explicit format wins (trimmed, case-insensitive, blank = absent); an unknown explicit value is an error, never a
   *  fallback to the key's extension. Without one, the key's last extension decides; else an error asking for a format. */
  def resolve(explicit: Option[String], objectKey: String): Either[String, ObjectFormat] =
    explicit.map(_.trim).filter(_.nonEmpty) match {
      case Some(value) =>
        ByName.get(value.toLowerCase).toRight(s"Unsupported object format '${shown(value)}': supported formats are $SupportedNames")
      case None =>
        extensionOf(objectKey).flatMap(ByExtension.get).toRight(
          s"Cannot tell the object format from its name: set the format to one of $SupportedNames"
        )
    }

  private def extensionOf(key: String): Option[String] = {
    val file = key.substring(key.lastIndexOf('/') + 1)
    val dot  = file.lastIndexOf('.')
    if (dot < 0) None else Some(file.substring(dot + 1).toLowerCase)
  }

  /** A caller-supplied value shown in a message: bounded and free of control characters. */
  private def shown(value: String): String = value.take(40).filter(c => c >= ' ' && c != '\u007f')
}
