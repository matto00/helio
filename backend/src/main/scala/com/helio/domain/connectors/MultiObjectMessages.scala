package com.helio.domain.connectors

import java.util.Locale

/** HEL-583 D8 and D9, HEL-587 D6: every text a prefix or glob read can end with. None carries input: no key, column name, URL or upstream text; an
 *  object is named by its position in name order, or as the newest one. Every error here is registered with `SourceReadLimits.isLimitError`
 *  ([[isMessage]]), so a run shows it instead of "Pipeline execution failed". The `Newest*` texts are those of a newest-mode read, which covers one
 *  object, so none of them advises matching fewer. */
object MultiObjectMessages {

  /** One read's bounds (D4). */
  val MaxObjects: Int       = 200
  val MaxBytes: Long        = 64L * 1024L * 1024L
  val MaxListPages: Int     = 10
  val MaxListedNames: Int   = MaxListPages * ObjectBucketSession.PageSize

  val BoundsText: String = s"$MaxObjects objects, ${MaxBytes / 1048576} MiB and $MaxListPages pages of names"

  val GcsListRefused: String = "Cloud Storage refused to list this bucket: reading a prefix or pattern needs the storage.objects.list permission on the bucket"
  val S3ListRefused: String =
    "S3 refused to list this bucket: reading a prefix or pattern needs the s3:ListBucket permission on the bucket, and the access key, secret and region must be right"
  val BucketNotFound: String = "The bucket was not found: check the bucket name"
  val ReadRefused: String    = "The key may not read a matched object: give it permission to read every object the prefix or pattern matches"
  val Changed: String        = "An object was changed or removed while the source was read; try again"
  val NoMatch: String        = "No object matches this prefix or pattern"
  val NoMatchWithinList: String =
    s"No object matches among the first $MaxListedNames names under this prefix; narrow the prefix or pattern"
  val NewestNotCertain: String =
    s"The bucket lists more names than one read covers ($MaxListPages pages of up to ${"%,d".formatLocal(Locale.ROOT, ObjectBucketSession.PageSize)}), " +
      "so its newest file cannot be told for certain; use a narrower prefix or pattern"
  val NoWriteTime: String = "The bucket did not give a valid write time for every matching object, so its newest file cannot be told"
  val Unordered: String = "The bucket did not list its objects in name order, so a prefix or pattern cannot be read from it"
  val BadListing: String = "The bucket's object listing could not be read"
  val TimeoutAdvice: String = "; match fewer objects"
  val NewestTimeoutAdvice: String = "; use a narrower prefix or pattern, or a smaller file"

  val UnknownFormat: String =
    "cannot tell the format from the object's name; set the format, or use a pattern that matches only data files (for example one ending in *.csv)"
  val UnreadableName: String = "its name has a '.' or '..' segment and cannot be read; use a pattern that leaves it out"
  private val TypeClashSuffix: String = " holds a different type than in an earlier object; make the objects agree or match fewer of them"
  private val CellsPrefix: String     = "The matched objects' rows and columns come to more than "
  private val NewestCellsPrefix: String = "The newest object's rows and columns come to more than "

  def budget(budgetBytes: Long): String =
    s"The matched objects' rows are larger than the ${budgetBytes / 1048576} MB one read may hold; lower the source's row cap or match fewer objects"

  def newestBudget(budgetBytes: Long): String =
    s"The newest object's rows are larger than the ${budgetBytes / 1048576} MB one read may hold; lower the source's row cap"

  def cells(max: Long): String = s"$CellsPrefix$max cells; lower the source's row cap or match fewer objects"

  def newestCells(max: Long): String = s"$NewestCellsPrefix$max cells; lower the source's row cap"

  /** `position` is 1-based, in name order. */
  def at(position: Int, message: String): String = s"Object $position (in name order): $message"

  def newestObject(message: String): String = s"The newest object: $message"

  /** `column` is the 1-based place of the column among the combined columns. */
  def typeClash(position: Int, column: Int): String = at(position, s"column $column$TypeClashSuffix")

  private val ObjectPrefix = """^(Object \d+ \(in name order\)|The newest object): """.r

  /** `err` with its object label removed, as a `Page n: ` prefix is for a paged read. */
  def withoutObjectPrefix(err: String): String = ObjectPrefix.replaceFirstIn(err, "")

  private val Exact: Set[String] =
    Set(GcsListRefused, S3ListRefused, BucketNotFound, ReadRefused, Changed, NoMatch, NoMatchWithinList, NewestNotCertain, NoWriteTime, Unordered,
      BadListing, UnknownFormat, UnreadableName)

  private val Budget = """^The (matched objects'|newest object's) rows are larger than the \d+ MB one read may hold; .*""".r

  /** True for a text of this object (the object label already removed by the caller). */
  def isMessage(err: String): Boolean =
    Exact.contains(err) || err.endsWith(TimeoutAdvice) || err.endsWith(NewestTimeoutAdvice) || err.endsWith(TypeClashSuffix) ||
      err.startsWith(CellsPrefix) || err.startsWith(NewestCellsPrefix) || Budget.pattern.matcher(err).matches()

  /** HEL-2284: the advisory of a create or infer over one file that holds more rows than the row cap. */
  def fileRowsNotice(rowCap: Int): String =
    s"The file holds more rows than the $rowCap-row run cap. Pipeline runs over this source will read only the first $rowCap rows, " +
      "and a column that starts later is not listed."

  /** D8 and task 4.2: the advisory of a create or infer whose read left something out. It states no total; the row-cap wording is used when the row
   *  cap cut the read. A newest read can only be cut by the row cap. */
  def readNotice(rowCapCut: Boolean, leftOut: Boolean, rowCap: Int, objectsRead: Int, newest: Boolean): Option[String] =
    if (rowCapCut) {
      val holder = if (newest) "The newest matching object holds" else "The matching objects hold"
      Some(s"$holder more rows than the $rowCap-row run cap. Pipeline runs over this source will read only the first $rowCap rows.")
    } else if (leftOut) {
      val first = if (objectsRead == 1) "object" else s"$objectsRead objects"
      Some(s"Pipeline runs over this source read only the first matching $first in name order, because one read covers at most $BoundsText, " +
        "so other matching objects may have been left out.")
    } else None
}
