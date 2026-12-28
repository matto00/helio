package com.helio.domain.engine

import com.helio.domain.model.{DataFieldType, InferredField, InferredSchema}
import spray.json._

import java.nio.charset.StandardCharsets
import java.util.{HashMap => JHashMap}
import scala.collection.mutable
import scala.jdk.CollectionConverters._

object SchemaInferenceEngine {

  // Public API

  /** A `Left` is the read-limit refusal of a batch whose nested names are too long (HEL-2205, [[JsonFlattener.detectMapPaths]]). */
  def fromJson(json: JsValue): Either[String, InferredSchema] = fromJson(json, SchemaCharge.None)

  /** [[fromJson]] reporting the counted reply to `charge` before the column list is built (HEL-2215). */
  def fromJson(json: JsValue, charge: SchemaCharge): Either[String, InferredSchema] =
    inferFromObjects(jsonRows(json), charge).map(InferredSchema(_))

  /** The rows schema inference reads from a JSON document (HEL-578 extracted this from `fromJson`, which calls it): the
   *  object elements of a top-level array (other elements are ignored), or a top-level object as the only row (HEL-858
   *  design D1: one accumulator path, not two); anything else is no rows. */
  def jsonRows(json: JsValue): Vector[JsObject] = json match {
    case JsArray(elements) => elements.collect { case obj: JsObject => obj }
    case obj: JsObject     => Vector(obj)
    case _                 => Vector.empty
  }

  /** Shared "rows in → InferredSchema out" facade (HEL-473): every `ConnectorDriver[Config]`'s `fetch`
   *  returns `Vector[JsValue]` (one `JsObject` per row) — this wraps that row shape into the
   *  `JsArray` `fromJson` expects, so new connectors get correct inference without hand-rolling the
   *  wrap themselves. A thin delegate, not a new inference path: identical output to
   *  `fromJson(JsArray(rows))` for any input. */
  def inferSchemaFromRows(rows: Vector[JsValue]): Either[String, InferredSchema] = fromJson(JsArray(rows))

  /** [[inferSchemaFromRows]] charging the rows pool through `charge` (HEL-2215). */
  def inferSchemaFromRows(rows: Vector[JsValue], charge: SchemaCharge): Either[String, InferredSchema] = fromJson(JsArray(rows), charge)

  def fromCsv(csv: String): InferredSchema = fromCsvLines(csvLines(csv))

  /** [[fromCsv]] over raw UTF-8 bytes: decodes one line at a time and streams the nullability
   *  fold over every row, so an upload never becomes a file-sized (or, as UTF-16, double-sized) `String`. */
  def fromCsvBytes(bytes: Array[Byte]): InferredSchema = fromCsvLines(csvLines(bytes))

  private def fromCsvLines(lines: Iterator[String]): InferredSchema = {
    if (!lines.hasNext) return InferredSchema(Seq.empty)
    val headerLine = lines.next()
    if (headerLine.trim.isEmpty) return InferredSchema(Seq.empty)

    val headers = parseRfc4180Row(headerLine)
    if (headers.isEmpty) return InferredSchema(Seq.empty)

    // HEL-1424: nullability streams over EVERY data row (never a whole-file toVector), skipping blank /
    // whitespace-only lines exactly as the row loader does (they produce no row).
    val dataRows = lines.filter(_.trim.nonEmpty)
    if (!dataRows.hasNext)
      return InferredSchema(headers.map(h => InferredField(h, displayName(h), DataFieldType.StringType, nullable = false)))

    // HEL-893 design D1: every column is StringType -- the CSV row loader
    // (`InProcessPipelineEngine.loadCsvRowsFromBytes`) materializes every non-blank cell as a `String`
    // (a blank cell is null, HEL-1408), and never casts it. Declaring anything else would be a promise the data
    // does not honour. Only nullability is inferred (from every data row, HEL-1424); type-widening
    // (`widenType`) has no caller left and is deleted per HEL-893 D1.
    val init: Vector[Boolean] = Vector.fill(headers.length)(false)

    val state = dataRows.foldLeft(init) { (colState, line) =>
      // HEL-868: padTo already treats a short/ragged row's missing trailing cells as empty, and
      // the fold below marks an empty cell nullable -- so CSV already honours absence as
      // evidence of nullability, with no code change needed here. It also conflates "empty" with
      // "absent" (both read as blank here; the row loader makes both null, HEL-1408), a divergence from JSON's three-way distinction that is
      // retained deliberately (design D3/D4): CSV has no on-the-wire encoding for the difference.
      val cells = csvDataCells(line, headers.length)
      colState.zip(cells).map { case (nullable, cell) =>
        nullable || cell.isEmpty
      }
    }

    val fields = headers.zip(state).map { case (name, nullable) =>
      InferredField(name, displayName(name), DataFieldType.StringType, nullable)
    }
    InferredSchema(fields)
  }

  /** HEL-578: the cells of one DATA line that inference keeps: no more than the header is wide, padded with blanks to it. */
  private[engine] def csvDataCells(line: String, headerWidth: Int): Vector[String] =
    parseRfc4180Row(line, headerWidth).padTo(headerWidth, "")

  def parseCsvRows(csv: String, maxRows: Int = 10): (Vector[String], Vector[Vector[String]]) =
    parseCsvRowsLines(csvLines(csv), maxRows)

  /** [[parseCsvRows]] over raw UTF-8 bytes, decoding only the lines it returns (plus any blank ones
   *  it skips). */
  def parseCsvRowsBytes(bytes: Array[Byte], maxRows: Int = 10): (Vector[String], Vector[Vector[String]]) =
    parseCsvRowsLines(csvLines(bytes), maxRows)

  private def parseCsvRowsLines(lines: Iterator[String], maxRows: Int): (Vector[String], Vector[Vector[String]]) = {
    if (!lines.hasNext) return (Vector.empty, Vector.empty)
    val headerLine = lines.next()
    if (headerLine.trim.isEmpty) return (Vector.empty, Vector.empty)
    val headers = parseRfc4180Row(headerLine)
    val rows = lines.filter(_.nonEmpty).take(maxRows).map(l => parseRfc4180Row(l, headers.length)).toVector // HEL-578: no wider than the header
    (headers, rows)
  }

  /** Words split at `.` and `_` (empty ones dropped) and before each capital, each lower-cased as a whole word and capitalised, joined by spaces: one pass, so
   *  time and memory are proportional to the name (HEL-2205). */
  def displayName(name: String): String = {
    val out   = new StringBuilder(name.length + 8)
    var start = 0
    def word(end: Int): Unit =
      if (end > start) {
        if (out.length > 0) out.append(' ')
        out.append(name.substring(start, end).toLowerCase.capitalize)
      }
    var i = 0
    while (i < name.length) {
      val ch = name.charAt(i)
      if (ch == '.' || ch == '_') {
        word(i)
        start = i + 1
      } else if (ch.isUpper && i > start) {
        word(i)
        start = i
      }
      i += 1
    }
    word(name.length)
    out.toString
  }

  // JSON helpers

  // HEL-858 design D1: flatten each object via the shared `JsonFlattener.leaves` traversal,
  // THEN merge over the resulting dotted paths -- rather than HEL-599's `mergeObjects`, which
  // merged raw objects at the top level BEFORE flattening and could only pick one `JsValue` per
  // key (first-non-null-wins), so a nested subtree from object 0 won its sub-keys wholesale and
  // a column's type was fixed by whichever value happened to be sampled first. Union-over-paths
  // makes recursion fall out structurally -- `leaves` already recurses -- instead of being
  // reimplemented as a second recursive walk with its own depth bound and collision semantics.
  // `mergeObjects` had no other caller (verified by grep) and is deleted, not left dead.
  //
  // Per-path accumulator: the widened `DataFieldType` over all non-null values seen so far at
  // that path (`None` until the first non-null value arrives), plus `presentNonNullCount` -- the
  // number of sampled objects that supplied a present, non-null value at this path.
  //
  // HEL-868 design D1/D2: nullability is derived at projection time as
  // `presentNonNullCount < objects.size`, a single composed rule that treats absence and an
  // explicit `JsNull` leaf identically -- both simply fail to increment the count. This replaces
  // HEL-858's "design D2 -- absence never contributes" boolean, which is now the codified defect:
  // a path unioned in from a minority of sampled objects was advertised non-nullable. A count
  // compared against a constant total is order-independent by construction (addition commutes).
  private case class PathAcc(dataType: Option[DataFieldType], presentNonNullCount: Int)

  private def inferFromObjects(objects: Seq[JsObject], charge: SchemaCharge): Either[String, Seq[InferredField]] =
    // HEL-1015 design D1: classify map-vs-struct ONCE over the whole batch and pass the same
    // set to every per-object `leaves` call, so the schema this method returns and the rows
    // `PipelineRowJson.jsRowToRow` materialises from the same batch always agree.
    // HEL-2215: the counts are known before `fieldsOver` builds anything, so the charge is taken (or refused) first.
    JsonFlattener.detectColumns(objects).flatMap(c => charge.around(c.columns, c.columnNameChars)(fieldsOver(objects, c.mapPaths)))

  private def fieldsOver(objects: Seq[JsObject], mapPaths: Set[String]): Seq[InferredField] = fieldsAndUntyped(objects, mapPaths)._1

  /** HEL-606: the columns of a batch under map paths decided by the caller, and the names among them that were never anything but null. */
  private[helio] def fieldsAndUntyped(objects: Seq[JsObject], mapPaths: Set[String]): (Seq[InferredField], Seq[String]) = {
    val accByPath = objects.foldLeft(Map.empty[String, PathAcc]) { (acc, obj) =>
      JsonFlattener.leaves(obj, mapPaths).foldLeft(acc) { case (m, (path, value)) =>
        val prior = m.getOrElse(path, PathAcc(None, presentNonNullCount = 0))
        value match {
          case JsNull =>
            // design D3 (unchanged): JsNull never participates in the widening join -- a path
            // seen as null in one object and numeric in another still infers as the numeric type
            // (design D7), not StringType. HEL-868: it also increments nothing, so it makes the
            // path nullable by the same arithmetic as absence does.
            m.updated(path, prior)
          case _ if prior.dataType.contains(DataFieldType.StringType) =>
            // HEL-2284: joining string with any type is string, so the value is counted but not typed (typing text tries four date formats).
            m.updated(path, prior.copy(presentNonNullCount = prior.presentNonNullCount + 1))
          case other =>
            val (valueType, _) = inferJsonType(other)
            val widened = prior.dataType match {
              case None       => valueType
              case Some(seen) => widenJson(seen, valueType)
            }
            m.updated(path, PathAcc(Some(widened), prior.presentNonNullCount + 1))
        }
      }
    }
    // design D4: `leaves` sorts per object, but the union spans many objects, so re-sort the
    // merged path set globally for a stable, order-independent field sequence.
    val sorted = accByPath.toSeq.sortBy(_._1)
    val fields = sorted.map { case (path, PathAcc(dataTypeOpt, presentNonNullCount)) =>
      // A path that was only ever seen as JsNull (dataTypeOpt empty) infers StringType, matching
      // inferJsonType(JsNull) and the "all-null path is a nullable string" spec scenario.
      val nullable = presentNonNullCount < objects.size
      InferredField(path, displayName(path), dataTypeOpt.getOrElse(DataFieldType.StringType), nullable)
    }
    (fields, sorted.collect { case (path, PathAcc(None, _)) => path })
  }

  // HEL-891 design D2/D8: a SHALLOW union across the TOP-LEVEL keys of each `JsObject` in
  // `objects`, sharing `inferFromObjects`'s type lattice (`inferJsonType`/`widenJson`) but
  // deliberately NOT calling `JsonFlattener.leaves` -- pipeline-output rows are already-projected
  // columns stored un-flattened (design D2), so flattening here would describe a schema whose
  // dotted keys the stored rows do not have. HEL-1424: nullability is computed here as
  // `presentNonNullCount < objects.size` (JsNull or absent counts as null), mirroring `inferFromObjects`.
  def inferShallowFromJsObjects(objects: Vector[JsObject]): Seq[InferredField] = {
    // HEL-2234: the accumulators sit in a `java.util` map (a crowded bin becomes a tree), not a Scala immutable one, which is quadratic for a pivot's 16,000 same-hash names;
    // the result is sorted by key below, so the order the map holds them in never shows.
    val accByKey = new JHashMap[String, PathAcc]
    objects.foreach { obj =>
      obj.fields.foreach { case (key, value) =>
        val prior = Option(accByKey.get(key)).getOrElse(PathAcc(None, presentNonNullCount = 0))
        value match {
          case JsNull =>
            // design D8: an explicit JsNull MUST be branched on FIRST and contributes NOTHING
            // to the type join. inferJsonType(JsNull) returns StringType, and folding that
            // through widenJson against a numeric accumulator would hit the catch-all and
            // widen the WHOLE column to string -- one null cell anywhere would poison it.
            // Leave the accumulator exactly as it was.
            accByKey.put(key, prior)
          case other =>
            val (valueType, _) = inferJsonType(other)
            val widened = prior.dataType match {
              case None       => valueType
              case Some(seen) => widenJson(seen, valueType)
            }
            accByKey.put(key, PathAcc(Some(widened), prior.presentNonNullCount + 1))
        }
      }
    }
    // Sort the merged key set globally for order-independence, matching inferFromObjects.
    accByKey.asScala.toSeq.sortBy(_._1).map { case (key, PathAcc(dataTypeOpt, presentNonNullCount)) =>
      // design D6: every key in the union MUST appear, including one that was JsNull (or absent
      // from every object it appeared with a non-null value) -- falls back to StringType,
      // matching inferJsonType(JsNull) and today's inferFieldType(null) => "string".
      InferredField(key, displayName(key), dataTypeOpt.getOrElse(DataFieldType.StringType), nullable = presentNonNullCount < objects.size)
    }
  }

  // HEL-858 design D3: the JSON widening join -- a true lattice (commutative, associative,
  // idempotent, StringType at top). HEL-893 deleted the CSV path's parallel `widenType` (CSV now
  // always reports StringType, matching what the row loader actually materializes), so this join
  // no longer diverges from a sibling CSV lattice -- it is simply the JSON/REST/SQL path's own,
  // order-independent join.
  private def widenJson(a: DataFieldType, b: DataFieldType): DataFieldType = join(a, b).getOrElse(DataFieldType.StringType)

  /** HEL-583 D6: the one table of which two types hold the same data: equal, integer with float, timestamp with string. `None` for any other pair,
   *  which widens to string within one object and is refused across the objects of a multi-object read. */
  private[helio] def join(a: DataFieldType, b: DataFieldType): Option[DataFieldType] = {
    import DataFieldType._
    if (a == b) Some(a)
    else
      (a, b) match {
        case (IntegerType, FloatType) | (FloatType, IntegerType)       => Some(FloatType)
        case (TimestampType, StringType) | (StringType, TimestampType) => Some(StringType)
        case _                                                         => None
      }
  }

  /** The type of a column's non-null values within one batch, as inference gives it; `None` when there is none. */
  private[helio] def columnType(values: Iterator[JsValue]): Option[DataFieldType] =
    values.filter(_ != JsNull).foldLeft(Option.empty[DataFieldType]) { (seen, value) =>
      val (valueType, _) = inferJsonType(value)
      Some(seen.fold(valueType)(widenJson(_, valueType)))
    }

  private def inferJsonType(value: JsValue): (DataFieldType, Boolean) = value match {
    case JsNull        => (DataFieldType.StringType, true)
    case _: JsBoolean  => (DataFieldType.BooleanType, false)
    case JsNumber(n)   =>
      if (n.scale <= 0 || n.remainder(BigDecimal(1)) == BigDecimal(0))
        (DataFieldType.IntegerType, false)
      else
        (DataFieldType.FloatType, false)
    case JsString(s)   =>
      if (isTimestamp(s)) (DataFieldType.TimestampType, false)
      else (DataFieldType.StringType, false)
    case _             => (DataFieldType.StringType, false) // arrays, objects at leaf
  }

  // HEL-1076 tasks.md 2.1: delegates to the shared TimestampParsing helper (behavior-preserving
  // extraction) so DatasetRowValidator shares this exact definition.
  private def isTimestamp(s: String): Boolean = TimestampParsing.looksLikeTimestamp(s)

  // CSV helpers

  /** Lazily yields what `csv.split("\n", -1)` would after normalizing CRLF/CR to LF (so a trailing
   *  line break yields a final empty line, and an empty string yields one empty line), each
   *  `stripTrailing`'d. Lazy so a caller that needs only a head prefix never materializes a
   *  `String` per line of a file that can be tens of MiB. */
  private def csvLines(csv: String): Iterator[String] = new Iterator[String] {
    private var pos  = 0
    private var done = false

    def hasNext: Boolean = !done

    def next(): String = {
      val len = csv.length
      var end = pos
      while (end < len && csv.charAt(end) != '\n' && csv.charAt(end) != '\r') end += 1
      val line = csv.substring(pos, end).stripTrailing()
      if (end >= len) done = true
      else {
        pos = if (csv.charAt(end) == '\r' && end + 1 < len && csv.charAt(end + 1) == '\n') end + 2 else end + 1
      }
      line
    }
  }

  /** Byte-level twin of the `String` overload: same line breaks (LF, CR, CRLF are ASCII and never
   *  occur inside a multi-byte UTF-8 sequence, so splitting bytes is safe), same trailing empty
   *  line, but each line is decoded only when asked for. */
  private def csvLines(bytes: Array[Byte]): Iterator[String] = new Iterator[String] {
    private var pos  = 0
    private var done = false

    def hasNext: Boolean = !done

    def next(): String = {
      val len = bytes.length
      var end = pos
      while (end < len && bytes(end) != '\n' && bytes(end) != '\r') end += 1
      val line = new String(bytes, pos, end - pos, StandardCharsets.UTF_8).stripTrailing()
      if (end >= len) done = true
      else pos = if (bytes(end) == '\r' && end + 1 < len && bytes(end + 1) == '\n') end + 2 else end + 1
      line
    }
  }

  private[engine] def parseRfc4180Row(line: String, maxCells: Int = Int.MaxValue): Vector[String] = {
    val fields = mutable.ArrayBuffer.empty[String]
    val buf    = new StringBuilder
    var inQuotes = false
    var i = 0
    while (i < line.length) {
      val ch = line.charAt(i)
      if (inQuotes) {
        if (ch == '"') {
          if (i + 1 < line.length && line.charAt(i + 1) == '"') {
            buf.append('"')
            i += 1
          } else {
            inQuotes = false
          }
        } else {
          buf.append(ch)
        }
      } else {
        ch match {
          case '"' => inQuotes = true
          case ',' =>
            fields += buf.toString.trim
            buf.clear()
            if (fields.size >= maxCells) return fields.toVector // HEL-578: cells past the header's width are never stored
          case c => buf.append(c)
        }
      }
      i += 1
    }
    fields += buf.toString.trim
    fields.toVector
  }
}
