package com.helio.domain.engine

import com.helio.domain.connectors.{GoogleSheetsMessages, LargeReadGate, MultiObjectMessages, OAuthTokenMessages, SnowflakeMessages, SqlTls, TwitchMessages}
import com.helio.domain.features.FeatureFlags
import com.helio.domain.model.{BigQuerySource, DataSource, GcsSource, RestApiConfig, RestSource, S3Source, SnowflakeSource, SqlSource}
import spray.json.{JsNull, JsNumber, JsValue}

import java.util.{HashMap => JHashMap}
import scala.collection.mutable

/** HEL-1012 D1: the one home of every source-read limit. `DefaultRowCap` is the only definition of the default row cap: the engine, the
 *  truncation notice, `CreateSourceEnvelope` and the persisted-record reader all read it from here. */
object SourceReadLimits {

  /** The row cap of a REST or SQL source that sets none: exactly 1000 (HEL-861 / HEL-1012). */
  val DefaultRowCap: Int = 1000

  /** The per-source row-cap ceiling (owner ruling 2026-12-02). */
  val RowCapCeiling: Int = 25000

  /** The per-source `maxResponseBytes` ceiling: covers the 14.6 MB (13.9 MiB) Sleeper dictionary (D4, `measurements.md`). */
  val MaxResponseBytesCeiling: Long = 16L * 1024L * 1024L

  /** D11: the JSON-value budget of an opt-in (raised body limit) 2xx body, from `LargeReadHeapSpec` (`measurements.md`). */
  val MaxJsonValues: Long = 750000L

  /** HEL-2205 D1: the characters of a flattened name that cost nothing (a name is already priced by the reply that spells its parts). */
  val NestedNameFreeChars: Long = 64L

  /** HEL-2205 D1: the most counted characters past [[NestedNameFreeChars]] that the nested names of one batch may repeat (summed over every name and row). */
  val MaxNestedNameExcessChars: Long = 4L * 1024L * 1024L

  /** The most counted characters (none free) that the distinct nested names of one batch may hold: the longest reply that could spell them out. */
  val MaxDistinctNestedNameChars: Long = MaxResponseBytesCeiling

  /** HEL-2205: the fixed message of a batch whose nested names are over a limit; it quotes no key. */
  val NestedNamesTooLongMessage: String =
    "The response's nested field names are too long to flatten (a parent's name is repeated for every field under it); " +
      "set the root selector below the long names, or select fewer records"

  /** HEL-2205 D1: the length of `s` as written in JSON, at most: a control character counts 6, a quote or backslash 2, any other character 1. */
  def jsonCountedLength(s: String): Long = {
    var total = 0L
    var i     = 0
    while (i < s.length) {
      val c = s.charAt(i)
      total += (if (c < ' ') 6L else if (c == '"' || c == '\\') 2L else 1L)
      i += 1
    }
    total
  }

  /** D5: concurrent opt-in reads per instance: max(1, min(4, floor(192 MB / worst in-permit))), `measurements.md`. */
  val LargeReadPermits: Int = 1

  /** D11: the curated error of an opt-in body over [[MaxJsonValues]]; the engine names the source (see [[forSource]]). */
  val TooManyValuesMessage: String = s"The response holds too many JSON values (more than $MaxJsonValues); select fewer records or narrow the response"

  // ---- HEL-1961: default-limit (8 MiB) REST reads ------------------------------------------------------------------------------

  private val Mb = 1024L * 1024L

  /** D3: the parse-heap estimate one default-limit page may be admitted at, 25% of the modelled 1,536 MB prod heap (3 GiB x 50%; HEL-578 moved it from 2 GiB x 75%, the same heap). */
  val DefaultReadBudgetMb: Long = 384L

  /** D4: the per-instance parse pool every default-limit page reserves its estimate from. */
  val DefaultReadPoolMb: Long = 384L

  /** D4a: the per-instance pool of buffered 2xx bodies, reserved before the request is sent (thirty-two 8 MiB bodies). */
  val DefaultReadBodyPoolMb: Long = 256L

  /** D4a: default-limit requests one connector owner (or ephemeral caller) may have in flight at once (owner ruling 2). */
  val PerPrincipalSlots: Int = 4

  // D2 (measured, `measurements.md`): E = 82 B x values + 82 B x keys + 4.25 B x body bytes, an upper bound of at least 1.10 x the
  // measured reading of every shape in `DefaultReadHeapSpec`, minimal at the densest body (one-digit numbers).
  // HEL-2215 D9: plus 240 B x the width, the column count (`JsonFlattener.detectColumns`) that runs over the parsed tree while the reservation is held
  // (measured 107-213 B per distinct key of a level, `measurements.md`): the keys of the widest single object or the distinct keys at the widest depth,
  // whichever is more; small for a body whose rows repeat their keys.
  private val BytesPerValue         = 82L
  private val BytesPerKey           = 82L
  private val BytesPerWideObjectKey = 240L

  /** The estimated heap in bytes of a body holding `values` JSON values and `keys` object keys in `bodyBytes` bytes, whose column count builds `width` entries
   *  (`JsonValueScan.WideCounts.width`: the keys of the widest single object, or the distinct keys summed over the nesting depths if more, since the column count
   *  holds one entry per distinct key among all the rows of a level, and keeps the entries of every level it is inside of): the parsed tree plus the column count over it. */
  def estimateParseBytes(values: Long, keys: Long, bodyBytes: Long, width: Long): Long =
    BytesPerValue * values + BytesPerKey * keys + bodyBytes * 17L / 4L + BytesPerWideObjectKey * width

  val DefaultReadBudgetBytes: Long   = DefaultReadBudgetMb * Mb
  val DefaultReadPoolBytes: Long     = DefaultReadPoolMb * Mb
  val DefaultReadBodyPoolBytes: Long = DefaultReadBodyPoolMb * Mb

  private val TooDensePrefix = "The response is too dense to read safely"

  /** D3: a default-limit page whose estimate is over [[DefaultReadBudgetMb]]; refused before it is decoded. */
  def tooDenseMessage(values: Long, bodyBytes: Long): String =
    s"$TooDensePrefix (about $values JSON values in ${math.max(1L, (bodyBytes + Mb - 1) / Mb)} MiB); select fewer records or narrow the response"

  /** D4a: one owner (or ephemeral caller) is at its [[PerPrincipalSlots]] in-flight default-limit requests. */
  val PerPrincipalBusyMessage: String =
    s"Too many REST or BigQuery source reads are running at once for the account that owns this source's connector (at most $PerPrincipalSlots at a time); " +
      "wait for its other runs, previews or schema checks of REST or BigQuery sources to finish, then try again"

  /** The paging time-budget error's fixed prefix (`RestPagedFetch`'s `budgetError`). */
  val PagingBudgetPrefix: String = "Pagination exceeded its"

  private val PagePrefix = """^Page \d+: """.r

  /** D4d: a limit message with its optional `Page n: ` prefix removed, and (HEL-583) its `Object n (in name order): ` prefix. */
  private def withoutPagePrefix(err: String): String = MultiObjectMessages.withoutObjectPrefix(PagePrefix.replaceFirstIn(err, ""))

  /** Names the source in every limit error, keeping a `Page n: ` prefix in the final text; every other connector error passes through. */
  def forSource(sourceName: String, err: String): String =
    if (isLimitError(err)) s"""Source "$sourceName": $err""" else err

  /** True for the curated messages of a read refused by a limit (never carries a response body or a credential): the engine raises these
   *  as a [[SourceReadLimitException]], which the run reports as is instead of the generic "Pipeline execution failed". A parameterised
   *  message is matched by its fixed prefix, with or without the `Page n: ` prefix a later page's error carries (D4d). */
  def isLimitError(err: String): Boolean = {
    val e = withoutPagePrefix(err)
    GoogleSheetsMessages.isMessage(e) || e == FeatureFlags.GcsSourceOffMessage || e == FeatureFlags.BigQuerySourceOffMessage || e == FeatureFlags.S3SourceOffMessage || e.contains(ObjectTooLargeMarker) || e == TooManyValuesMessage || e == SqlTls.RefusedMessage || e == LargeReadGate.BusyMessage || e == PerPrincipalBusyMessage || e == SourceRowsBusyMessage ||
    e == NestedNamesTooLongMessage || SchemaReadLimits.isLimitError(e) || FileSourceMessages.isMessage(e) || MultiObjectMessages.isMessage(e) || OAuthTokenMessages.isMessage(e) || TwitchMessages.isMessage(e) || SnowflakeMessages.isLimitError(e) || e.startsWith(TooDensePrefix) || e.startsWith(PagingBudgetPrefix) ||
    e.startsWith(BodyTooLargePrefix) || e.startsWith(MaxRequestsPrefix) || e.startsWith(StoredBodyLimitPrefix) ||
    e.startsWith(SqlPostgresFetchPrefix) || e.startsWith(SqlMysqlFetchPrefix) || e.startsWith(SqlBudgetPrefix) || isHeaderRowLimit(e) || e.startsWith(StoredRowCapPrefix) || e.startsWith(BigQueryTotalPrefix)
  }

  /** HEL-564: the fixed middle of `ObjectFormatLimits.message` ("CSV object is too large: objects are limited to ..."), the one text every object-format limit breach carries. */
  val ObjectTooLargeMarker: String = " object is too large: objects are limited to "

  /** The opening claim of an object-storage read of up to `maxRows` rows: the same per-row rate and ceiling as a BigQuery read. */
  def objectClaimBytes(maxRows: Int): Long = bigQueryClaimBytes(maxRows)

  lazy val ObjectReadBudgetBytes: Long = SqlReadBudgetBytes // HEL-583: the kept rows of one prefix or glob read, the SQL and BigQuery limit

  // ---- HEL-2211: the total a BigQuery read may hold -------------------------------------------------------------------------------

  /** The heap one BigQuery read may hold: the SQL read's limit (same kind of source, below the rows pool, so a read meets its own limit before "busy"). */
  lazy val BigQueryReadBudgetBytes: Long = SqlReadBudgetBytes // lazy: the SQL limit is defined further down this object

  val BigQueryTotalPrefix: String = "The BigQuery result is larger than the "

  lazy val BigQueryTotalMessage: String =
    s"$BigQueryTotalPrefix${SqlReadBudgetMb} MB one BigQuery read may hold; a saved BigQuery source can't be changed, so create a new one with a lower row cap or a query that selects fewer or narrower columns"

  /** A page over the 8 MiB page limit; starts with [[BodyTooLargePrefix]] and, unlike [[bodyTooLargeMessage]], gives advice that fits a BigQuery source. */
  lazy val BigQueryPageMessage: String =
    s"${BodyTooLargePrefix}8 MiB limit on one BigQuery page; a saved BigQuery source can't be changed, so create a new one with a lower row cap or a query that selects fewer or narrower columns"

  /** The opening claim of a BigQuery read of up to `maxRows` rows: the REST per-row rate, never past the read's own limit. */
  def bigQueryClaimBytes(maxRows: Int, budgetBytes: Long = BigQueryReadBudgetBytes): Long = math.min(budgetBytes, restClaimBytes(maxRows))

  // ---- HEL-2203: header-row shaping ------------------------------------------------------------------------------------------------

  /** Columns a `header_row` header may name. No other limit counts columns; Google's default sheet has 26, and at the default row cap the cell budget stops at 750. */
  val MaxHeaderColumns: Int = 1000

  /** Characters of one column name (a string after trim, or a number's plain text); a Google Form puts a whole question in a header cell. */
  val MaxHeaderNameChars: Int = 1000

  /** Column names that may share one `String.hashCode`: hashed maps of such names are quadratic, and the user picks the names. */
  val MaxSameHashNames: Int = 8

  val HeaderColumnsPrefix: String   = "The header row has more than "
  val HeaderNamePrefix: String      = "The name of column "
  val HeaderSameHashPrefix: String  = "Too many column names share one hash code"
  val HeaderCellsPrefix: String     = "The columns times the rows to read come to more than "
  val HeaderTextPrefix: String      = "The column names repeated over the rows to read are longer than "

  private def isHeaderRowLimit(e: String): Boolean =
    e.startsWith(HeaderColumnsPrefix) || e.startsWith(HeaderNamePrefix) || e.startsWith(HeaderSameHashPrefix) ||
    e.startsWith(HeaderCellsPrefix) || e.startsWith(HeaderTextPrefix)

  val HeaderColumnsMessage: String = s"$HeaderColumnsPrefix$MaxHeaderColumns columns; narrow the range to fewer columns"

  /** `position` is the 1-based column; the text names the column by its place, never by its name. */
  def headerNameMessage(position: Int): String = s"$HeaderNamePrefix$position is longer than $MaxHeaderNameChars characters; shorten that column's name"

  /** True when more than `MaxSameHashNames` different `names` share one hash code. One pass that stops at the ninth different name of a hash
   *  code; the names are never echoed. Each hash code keeps its names in a `TreeSet` (string order), never a hashed set or `distinct`, because
   *  same-hash names would make a hashed set quadratic. The outer map is a `java.util.HashMap` (HEL-2212): it turns a crowded bucket into a tree, so hash codes
   *  picked to share a bucket cost a logarithm each, where a Scala mutable map walks a chain. */
  def tooManySameHash(names: Iterable[String]): Boolean = {
    val byHash = new JHashMap[Int, mutable.TreeSet[String]]
    names.iterator.exists { name =>
      var group = byHash.get(name.hashCode)
      if (group == null) { group = mutable.TreeSet.empty[String]; byHash.put(name.hashCode, group) }
      group += name
      group.size > MaxSameHashNames
    }
  }

  val HeaderSameHashMessage: String = s"$HeaderSameHashPrefix (more than $MaxSameHashNames of them); rename some columns"

  /** HEL-2212: the same refusal for a reply's field names (flattened JSON), where the user can pick the root selector. */
  val FlattenSameHashMessage: String =
    s"$HeaderSameHashPrefix (more than $MaxSameHashNames of them); set the root selector to a part of the response without these names"

  val HeaderCellsMessage: String = s"$HeaderCellsPrefix$MaxJsonValues cells; lower the source's row cap or narrow the range"

  val HeaderTextMessage: String =
    s"$HeaderTextPrefix$MaxResponseBytesCeiling characters; lower the source's row cap, shorten the column names or narrow the range"

  // ---- HEL-1964: statuses and curated text of the refusals that were generic ------------------------------------------------------

  /** `Retry-After` of a busy refusal (503): the bounded busy wait is 30 s, so the pool was full that long; 10 s spaces a retry without stranding the caller. */
  val BusyRetryAfterSeconds: Long = 10L

  /** True for the busy refusals (the read pools, the owner's slots), with or without a `Page n: ` prefix, for an unavailable token URL (HEL-595)
   *  and for Twitch (HEL-2257) or Google Sheets (HEL-2266) failing: transient, not the caller's doing, so the only ones answered 503, not 422. */
  def isBusyError(err: String): Boolean = {
    val e = withoutPagePrefix(err)
    e == LargeReadGate.BusyMessage || e == PerPrincipalBusyMessage || e == SourceRowsBusyMessage || OAuthTokenMessages.isUnavailable(e) || TwitchMessages.isUpstream(e) || GoogleSheetsMessages.isUpstream(e)
  }

  // ---- HEL-1987: the per-instance rows pool (owner ruling 2026-12-06, design D12; measurements.md) -----------------------------------

  /** D12.1: the heap the rows of concurrent source reads may hold, per instance, until the run walk takes them over. */
  val SourceRowsPoolMb: Long    = 352L
  val SourceRowsPoolBytes: Long = SourceRowsPoolMb * Mb

  /** D12.4: one shared claim deadline per HTTP request; 30 s per claim for background units (scheduler, auto-runs, Output backfill). */
  val SourceRowsRequestWaitSeconds: Int    = 10
  val SourceRowsBackgroundWaitSeconds: Int = 30

  /** D5: a waiter older than this is aged; nothing queued behind it is granted ahead of it. Ruled: 10 s, the request bound. */
  val SourceRowsFairnessMillis: Long = 10000L // owner ruling 2026-12-06T17:29Z, option 2: the request bound

  /** D12.2: claim bytes per row of a SQL read (7.1 KiB) and of a REST read (8 KiB), from the task 1 fit. */
  val SourceRowsClaimBytesPerSqlRow: Long  = 7271L
  val SourceRowsClaimBytesPerRestRow: Long = 8192L

  /** The claim of a SQL read: its driver reserve plus the rows it may keep, never past the per-read budget. */
  def sqlClaimBytes(maxRows: Int, driverReserve: Long, budgetBytes: Long = SqlReadBudgetBytes): Long =
    driverReserve + math.max(0L, math.min(budgetBytes - driverReserve, maxRows.toLong * SourceRowsClaimBytesPerSqlRow))

  /** The claim of a REST read of up to `maxRows` rows. */
  def restClaimBytes(maxRows: Int): Long = maxRows.toLong * SourceRowsClaimBytesPerRestRow

  /** D12.2: the kept-rows estimate of REST rows (and of a dataset's row arrays): 8 B per row, 152 B per JSON value, 36 B per key, 2 B per string char. */
  def restRowBytes(rows: Long, values: Long, keys: Long, chars: Long): Long = 8L * rows + 152L * values + 36L * keys + 2L * chars

  /** D12.3: the CSV/text/PDF estimate from the allocation-free `CsvLimits.scan` counts and the byte length: 8 B per row, 76 B per cell, 2.45 B per byte. */
  def csvClaimBytes(rows: Long, cells: Long, bytes: Long): Long = 8L * rows + 76L * cells + bytes * 49L / 20L

  val SourceRowsBusyMessage: String =
    s"Server busy holding other source reads' rows (at most $SourceRowsPoolMb MB per server at a time); try again shortly"

  /** The fixed prefix of [[bodyTooLargeMessage]]. */
  val BodyTooLargePrefix: String = "The response body is larger than the "

  /** A 2xx body over the body limit in force (a source's `maxResponseBytes` or the server default): names the limit and how to raise it. At the ceiling
   *  there is nothing to raise, so it says so. */
  def bodyTooLargeMessage(limit: Long): String =
    if (limit >= MaxResponseBytesCeiling) s"$BodyTooLargePrefix$MaxResponseBytesCeiling-byte limit, which is maxResponseBytes's ceiling; narrow the response"
    else s"$BodyTooLargePrefix$limit-byte limit; raise the source's maxResponseBytes (at most $MaxResponseBytesCeiling) or narrow the response"

  /** The fixed prefix of [[maxRequestsMessage]]. */
  val MaxRequestsPrefix: String = "Pagination did not finish within maxRequests"

  /** A paged read that was still seeing more pages when it spent its `maxRequests`. */
  def maxRequestsMessage(maxRequests: Int, ceiling: Int): String =
    s"$MaxRequestsPrefix ($maxRequests requests) and the source has more pages; raise maxRequests (at most $ceiling) or narrow the query"

  /** The fixed prefix of the error for a stored `maxResponseBytes` outside the allowed range (see [[bodyLimit]]). */
  val StoredBodyLimitPrefix: String = "A stored maxResponseBytes of "

  // ---- HEL-1963: SQL reads (SqlRowReader) ---------------------------------------------------------------------------------------

  /** D2: rows fetched per round trip on PostgreSQL (a fixed size; `adaptiveFetch` stays off). */
  val SqlFetchRows: Int = 500

  /** D2a: the whole-read deadline in seconds (also the statement's query timeout). */
  val SqlReadTimeoutSeconds: Int = 30

  /** D2: pgjdbc `maxResultBuffer`, the bytes one fetch batch may hold (per batch, never a percentage). */
  val SqlFetchBufferBytes: Long = 32L * Mb

  /** D3: Connector/J `maxAllowedPacket`, the largest mysql row; must stay below 16 MiB - 1 (a spec asserts it). */
  val SqlMaxRowBytes: Long = 8L * Mb

  /** D1: the heap one SQL read may hold (measured: `openspec/changes/archive/2026-12-04-bound-sql-read-memory/measurements.md`). */
  val SqlReadBudgetMb: Long    = 192L
  val SqlReadBudgetBytes: Long = SqlReadBudgetMb * Mb

  // D4 (measured, `measurements.md`): a row costs SqlRowOverheadBytes + its values; a string SqlValueOverheadBytes + SqlBytesPerChar x length,
  // a number SqlNumberBytes, a boolean or null SqlValueOverheadBytes. An upper bound of at least 1.10 x the full-path peak of every measured shape.
  val SqlRowOverheadBytes: Long   = 256L
  val SqlValueOverheadBytes: Long = 144L
  val SqlBytesPerChar: Long       = 2L
  val SqlNumberBytes: Long        = 200L

  /** D3: Connector/J's row-by-row streaming fetch size. */
  val SqlMysqlStreamingFetchSize: Int = Integer.MIN_VALUE

  /** The estimated heap of one kept row from its already-priced values. */
  def sqlRowBytes(valueBytes: Long): Long = SqlRowOverheadBytes + valueBytes
  def sqlStringBytes(length: Int): Long   = SqlValueOverheadBytes + SqlBytesPerChar * length.toLong

  val SqlPostgresFetchPrefix = "The query's rows are too large to read in batches within "
  val SqlMysqlFetchPrefix    = "A row of the query result is larger than the "
  val SqlBudgetPrefix        = "The query result is larger than the "

  private val SqlAdvice = "select fewer or narrower columns (for example, leave out large text, json or binary columns)"

  private def sqlSize(bytes: Long, unit: String): String =
    if (bytes >= Mb) s"${bytes / Mb} $unit" else s"${bytes / 1024} K${unit.drop(1)}"

  /** D5: a PostgreSQL batch over the fetch limit ("batch", not "row": true whether one value or many medium rows tipped it). */
  def sqlPostgresFetchMessage(fetchBufferBytes: Long): String = s"$SqlPostgresFetchPrefix${sqlSize(fetchBufferBytes, "MiB")}; $SqlAdvice"

  /** D5: a mysql row over the packet limit. */
  def sqlMysqlFetchMessage(maxRowBytes: Long): String = s"$SqlMysqlFetchPrefix${sqlSize(maxRowBytes, "MiB")} a SQL source can read at once; $SqlAdvice"

  /** D5: the running estimate passed the per-read budget. */
  def sqlBudgetMessage(budgetBytes: Long): String =
    s"$SqlBudgetPrefix${sqlSize(budgetBytes, "MB")} a SQL source read may hold; select fewer rows or narrower columns, or lower the source's row cap"

  private val RowCapRange   = s"rowCap must be an integer from 1 to $RowCapCeiling"
  private val BytesRange    = s"maxResponseBytes must be an integer from 1 to $MaxResponseBytesCeiling"

  /** Type only: an integer JSON number that fits an `Int`. A range check is [[checkRowCapRange]]. A client picks the exponent, so the number is
   *  never turned into a `BigInt` first (`1E+1500000000` would be written out in full): `isValidInt` / `isValidLong` refuse it from its size. */
  def parseRowCap(v: JsValue): Either[String, Int] = v match {
    case JsNumber(n) if n.isValidInt => Right(n.toInt)
    case _                           => Left(RowCapRange)
  }

  /** Type only: an integer JSON number that fits a `Long`. A range check is [[checkMaxResponseBytesRange]]. */
  def parseMaxResponseBytes(v: JsValue): Either[String, Long] = v match {
    case JsNumber(n) if n.isValidLong => Right(n.toLong)
    case _                            => Left(BytesRange)
  }

  def checkRowCapRange(n: Int): Either[String, Int] =
    if (n >= 1 && n <= RowCapCeiling) Right(n) else Left(RowCapRange)

  def checkMaxResponseBytesRange(n: Long): Either[String, Long] =
    if (n >= 1L && n <= MaxResponseBytesCeiling) Right(n) else Left(BytesRange)

  /** Write-time: parse then range check, for an optional wire value. */
  def validatedRowCap(raw: Option[JsValue]): Either[String, Option[Int]] =
    raw.filter(_ != JsNull).fold[Either[String, Option[Int]]](Right(None))(v => parseRowCap(v).flatMap(checkRowCapRange).map(Some(_)))

  def validatedMaxResponseBytes(raw: Option[JsValue]): Either[String, Option[Long]] =
    raw.filter(_ != JsNull).fold[Either[String, Option[Long]]](Right(None))(v => parseMaxResponseBytes(v).flatMap(checkMaxResponseBytesRange).map(Some(_)))

  /** The effective row cap of a REST or SQL source: its `rowCap` or [[DefaultRowCap]]. A stored value outside the range (the ceiling may
   *  have been lowered since it was written) is a `Left` naming the source and the ceiling: the read fails, the value is never clamped. */
  def rowCap(ds: DataSource): Either[String, Int] = {
    val configured = ds match {
      case r: RestSource => r.config.rowCap
      case s: SqlSource  => s.config.rowCap
      case b: BigQuerySource => b.config.rowCap
      case g: GcsSource      => g.config.rowCap
      case x: S3Source       => x.config.rowCap
      case s: SnowflakeSource => s.config.rowCap
      case _             => None
    }
    configured.fold[Either[String, Int]](Right(DefaultRowCap))(n =>
      checkRowCapRange(n).left.map(msg => s"""Source "${ds.name}" has a stored rowCap of $n, which is outside the allowed range: $msg""")
    )
  }

  /** Everything the engine checks BEFORE it reads a source: the effective row cap, and for a REST source that its stored `maxResponseBytes` (if any) is
   *  still in range. A stored value over a later-lowered ceiling is a `Left` naming the source, so the run fails curated (a [[SourceReadLimitException]])
   *  without reaching the driver, whose own range check is then only a backstop. Returns the effective row cap. */
  def readLimits(ds: DataSource): Either[String, Int] =
    rowCap(ds).flatMap { cap =>
      ds match {
        case r: RestSource =>
          r.config.maxResponseBytes.fold[Either[String, Int]](Right(cap))(n =>
            checkMaxResponseBytesRange(n).map(_ => cap).left.map(msg => s"""Source "${ds.name}" has a stored maxResponseBytes of $n, which is outside the allowed range: $msg""")
          )
        case _ => Right(cap)
      }
    }

  /** The fixed prefix of the error for a stored `rowCap` outside the allowed range, met by a read that builds only `rowCap` rows (see [[configRowCap]]). */
  val StoredRowCapPrefix: String = "A stored rowCap of "

  /** The row limit of a REST config's own reads (inference, preview): its `rowCap` or [[DefaultRowCap]]; a stored value out of range is a `Left`, never clamped. */
  def configRowCap(config: RestApiConfig): Either[String, Int] = storedRowCap(config.rowCap)
  def storedRowCap(rowCap: Option[Int]): Either[String, Int] =
    rowCap.fold[Either[String, Int]](Right(DefaultRowCap))(n =>
      checkRowCapRange(n).left.map(msg => s"$StoredRowCapPrefix$n is outside the allowed range: $msg")
    )

  /** The effective 2xx body limit of a REST config: its `maxResponseBytes` or `systemDefault`; a stored value out of range is a `Left`. */
  def bodyLimit(config: RestApiConfig, systemDefault: Long): Either[String, Long] =
    config.maxResponseBytes.fold[Either[String, Long]](Right(systemDefault))(n =>
      checkMaxResponseBytesRange(n).left.map(msg => s"$StoredBodyLimitPrefix$n is outside the allowed range: $msg")
    )
}

/** A read refused by a source limit (HEL-1012): its message names the source and the limit and is safe to show a client. `busy` (HEL-1964) is set only
 *  for the transient refusals ([[SourceReadLimits.isBusyError]]), which answer 503 with a retry-after where every other limit answers 422. */
final class SourceReadLimitException(message: String, val busy: Boolean = false) extends IllegalArgumentException(message)
