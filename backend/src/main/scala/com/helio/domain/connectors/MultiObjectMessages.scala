package com.helio.domain.connectors

/** HEL-583 D8 and D9: every text a prefix or glob read can end with. None carries input: no key, column name, URL or upstream text; an object is
 *  named by its position in name order. Every error here is registered with `SourceReadLimits.isLimitError` ([[isMessage]]), so a run shows it
 *  instead of "Pipeline execution failed". */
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
  val Unordered: String = "The bucket did not list its objects in name order, so a prefix or pattern cannot be read from it"
  val BadListing: String = "The bucket's object listing could not be read"
  val TimeoutAdvice: String = "; match fewer objects"

  private val UnknownFormat: String =
    "cannot tell the format from the object's name; set the format, or use a pattern that matches only data files (for example one ending in *.csv)"
  private val UnreadableName: String = "its name has a '.' or '..' segment and cannot be read; use a pattern that leaves it out"
  private val TypeClashSuffix: String = " holds a different type than in an earlier object; make the objects agree or match fewer of them"
  private val CellsPrefix: String     = "The matched objects' rows and columns come to more than "

  def budget(budgetBytes: Long): String =
    s"The matched objects' rows are larger than the ${budgetBytes / 1048576} MB one read may hold; lower the source's row cap or match fewer objects"

  def cells(max: Long): String = s"$CellsPrefix$max cells; lower the source's row cap or match fewer objects"

  /** `position` is 1-based, in name order. */
  def at(position: Int, message: String): String = s"Object $position (in name order): $message"

  def unknownFormat(position: Int): String  = at(position, UnknownFormat)
  def unreadableName(position: Int): String = at(position, UnreadableName)

  /** `column` is the 1-based place of the column among the combined columns. */
  def typeClash(position: Int, column: Int): String = at(position, s"column $column$TypeClashSuffix")

  private val ObjectPrefix = """^Object \d+ \(in name order\): """.r

  /** `err` with its object position removed, as a `Page n: ` prefix is for a paged read. */
  def withoutObjectPrefix(err: String): String = ObjectPrefix.replaceFirstIn(err, "")

  private val Exact: Set[String] =
    Set(GcsListRefused, S3ListRefused, BucketNotFound, ReadRefused, Changed, NoMatch, NoMatchWithinList, Unordered, BadListing, UnknownFormat, UnreadableName)

  private val Budget = """^The matched objects' rows are larger than the \d+ MB one read may hold; .*""".r

  /** True for a text of this object (the object position already removed by the caller). */
  def isMessage(err: String): Boolean =
    Exact.contains(err) || err.endsWith(TimeoutAdvice) || err.endsWith(TypeClashSuffix) || err.startsWith(CellsPrefix) || Budget.pattern.matcher(err).matches()

  /** D8 and task 4.2: the advisory of a create or infer whose read left something out. It states no total; the row-cap wording is used when the row
   *  cap cut the read. */
  def readNotice(rowCapCut: Boolean, leftOut: Boolean, rowCap: Int, objectsRead: Int): Option[String] =
    if (rowCapCut)
      Some(s"The matching objects hold more rows than the $rowCap-row run cap. Pipeline runs over this source will read only the first $rowCap rows.")
    else if (leftOut) {
      val first = if (objectsRead == 1) "object" else s"$objectsRead objects"
      Some(s"Pipeline runs over this source read only the first matching $first in name order, because one read covers at most $BoundsText, " +
        "so other matching objects may have been left out.")
    } else None
}
