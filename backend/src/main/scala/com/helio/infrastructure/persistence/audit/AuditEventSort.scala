package com.helio.infrastructure.persistence.audit

/** Which column an audit list is ordered by (HEL-2047 design.md D1). The wire value is the exact, case-sensitive
 *  `sort` query value. */
sealed abstract class AuditSortField(val wire: String)

object AuditSortField {
  case object CreatedAt extends AuditSortField("createdAt")
  case object Action    extends AuditSortField("action")
  case object Resource  extends AuditSortField("resource")
  case object Actor     extends AuditSortField("actor")
  case object Source    extends AuditSortField("source")

  /** In wire order; the allow-list the route validates against. */
  val all: Vector[AuditSortField] = Vector(CreatedAt, Action, Resource, Actor, Source)
}

/** `asc` or `desc`. */
sealed abstract class AuditSortDirection(val wire: String)

object AuditSortDirection {
  case object Asc  extends AuditSortDirection("asc")
  case object Desc extends AuditSortDirection("desc")

  val all: Vector[AuditSortDirection] = Vector(Asc, Desc)
}

/** A validated caller-selected ordering for `GET /api/audit-events`. The only parser is [[AuditEventSort.fromQuery]]: the
 *  route never builds an ORDER BY from raw text. */
final case class AuditEventSort(field: AuditSortField, direction: AuditSortDirection)

object AuditEventSort {

  /** Today's order: newest first. An absent `sort`/`direction` means this. */
  val Default: AuditEventSort = AuditEventSort(AuditSortField.CreatedAt, AuditSortDirection.Desc)

  val allowedSorts: Vector[String]      = AuditSortField.all.map(_.wire)
  val allowedDirections: Vector[String] = AuditSortDirection.all.map(_.wire)

  /** Parses the raw values of the `sort` and `direction` query parameters (each the full list of occurrences, so a
   *  repeated parameter is seen, not silently first-wins). Exact-match and case-sensitive; an unknown, empty or repeated
   *  value is a `Left` message naming the parameter and the allowed values. Absent means the default. */
  def fromQuery(sort: Seq[String], direction: Seq[String]): Either[String, AuditEventSort] =
    for {
      field <- single("sort", sort, AuditSortField.all, Default.field)
      dir   <- single("direction", direction, AuditSortDirection.all, Default.direction)
    } yield AuditEventSort(field, dir)

  private def single[A](name: String, values: Seq[String], options: Vector[A], default: A)(implicit w: Wire[A]): Either[String, A] =
    values match {
      case Seq() => Right(default)
      case Seq(one) =>
        options.find(o => w.of(o) == one).toRight(invalid(name, one, options.map(w.of)))
      case _ => Left(s"Parameter '$name' must be given at most once; allowed: ${options.map(w.of).mkString(", ")}")
    }

  private def invalid(name: String, value: String, allowed: Vector[String]): String =
    s"Invalid $name '$value'; allowed: ${allowed.mkString(", ")}"

  private trait Wire[A] { def of(a: A): String }
  private implicit val fieldWire: Wire[AuditSortField]         = (a: AuditSortField) => a.wire
  private implicit val directionWire: Wire[AuditSortDirection] = (a: AuditSortDirection) => a.wire
}
