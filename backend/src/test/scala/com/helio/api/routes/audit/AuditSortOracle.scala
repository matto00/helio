package com.helio.api.routes.audit

import com.helio.api.protocols.audit.AuditEventResponse

import java.time.Instant

/** An independent in-test statement of the HEL-2047 ordering (design.md D1/D2): the expected order of a set of events
 *  under a sort/direction, built from the shared label fixture. Text compares in byte order (`String.compareTo` on the
 *  ASCII labels equals collation "C"), absent values are last in both directions, and every sort ends in
 *  `created_at DESC, id DESC`. */
object AuditSortOracle {

  private def actionLabel(code: String): String = AuditSortFixtures.actionLabels.getOrElse(code, code)
  private def actorLabel(source: String): String = AuditSortFixtures.actorLabels.getOrElse(source, source)

  private def keyOf(sort: String, e: AuditEventResponse): Seq[Option[String]] = sort match {
    case "createdAt" => Seq(Some(Instant.parse(e.createdAt)).map(_.toString)) // replaced by the tiebreak order below
    case "action"    => Seq(Some(actionLabel(e.action)))
    case "resource"  => Seq(Some(e.resourceType), e.resourceId)
    case "actor"     => Seq(Some(actorLabel(e.source)), e.actorTokenId)
    case "source"    => Seq(Some(e.source))
    case other       => throw new IllegalArgumentException(other)
  }

  private def cmpKeys(a: Seq[Option[String]], b: Seq[Option[String]], sign: Int): Int =
    a.zip(b).iterator.map {
      case (None, None)       => 0
      case (None, Some(_))    => 1 // NULLS LAST in both directions
      case (Some(_), None)    => -1
      case (Some(x), Some(y)) => sign * x.compareTo(y)
    }.find(_ != 0).getOrElse(0)

  /** Expected order of `events` under (`sort`, `direction`). */
  def expected(events: Seq[AuditEventResponse], sort: String, direction: String): Seq[AuditEventResponse] = {
    val sign = if (direction == "asc") 1 else -1
    events.sortWith { (a, b) =>
      val primary =
        if (sort == "createdAt") sign * Instant.parse(a.createdAt).compareTo(Instant.parse(b.createdAt))
        else cmpKeys(keyOf(sort, a), keyOf(sort, b), sign)
      if (primary != 0) primary < 0
      else {
        val byTime = Instant.parse(b.createdAt).compareTo(Instant.parse(a.createdAt)) // created_at DESC
        if (byTime != 0) byTime < 0 else b.id.compareTo(a.id) < 0 // id DESC
      }
    }
  }
}
