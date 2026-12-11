package com.helio.infrastructure.persistence.audit

import com.helio.infrastructure.persistence.audit.AuditEventRepository.AuditEventTable
import slick.ast.{Node, Ordering}
import slick.ast.Ordering.{Asc, Desc, NullsDefault, NullsLast}
import slick.jdbc.PostgresProfile.api._
import slick.lifted.{Ordered, SimpleExpression}

/** Builds the ORDER BY of `AuditEventRepository.findPaged` from a validated [[AuditEventSort]] (HEL-2047 design.md D1-D3).
 *  Only Slick column references and constant fragments are used, never caller text. Every text key is compared in byte
 *  order (`COLLATE "C"`) so the order is identical on every database; every ordering ends in `created_at DESC, id DESC`
 *  (`id` is the primary key), which makes it total, so offset paging never repeats or drops a row over an unchanged set. */
private[audit] object AuditEventOrdering {

  /** `<expr> COLLATE "C"`: a constant fragment appended to a text expression, never to the uuid token id. */
  private val collateC = SimpleExpression.unary[String, String] { (expr, qb) =>
    qb.expr(expr)
    qb.sqlBuilder += " COLLATE \"C\""
  }

  private val collateCOpt = SimpleExpression.unary[Option[String], Option[String]] { (expr, qb) =>
    qb.expr(expr)
    qb.sqlBuilder += " COLLATE \"C\""
  }

  /** `CASE col WHEN '<code>' THEN '<label>' ... ELSE col END`: orders by the text the user reads (design.md D2). */
  private def labelOf(column: Rep[String], labels: Map[String, String]): Rep[String] = {
    val pairs = labels.toVector.sortBy(_._1)
    val first = Case.If(column === pairs.head._1).Then(pairs.head._2: Rep[String])
    pairs.tail.foldLeft(first) { case (acc, (code, label)) => acc.If(column === code).Then(label: Rep[String]) }.Else(column)
  }

  private def term(rep: Rep[_], direction: Ordering.Direction, nulls: Ordering.NullOrdering = NullsDefault) =
    rep.toNode -> Ordering(direction, nulls)

  def apply(sort: AuditEventSort)(t: AuditEventTable): Ordered = {
    val dir: Ordering.Direction = if (sort.direction == AuditSortDirection.Asc) Asc else Desc
    val primary: Vector[(Node, Ordering)] = sort.field match {
      case AuditSortField.CreatedAt => Vector(term(t.createdAt, dir))
      case AuditSortField.Action    => Vector(term(collateC(labelOf(t.action, AuditEventLabels.actions)), dir))
      case AuditSortField.Resource =>
        Vector(term(collateC(t.resourceType), dir), term(collateCOpt(t.resourceId), dir, NullsLast))
      case AuditSortField.Actor  => Vector(term(collateC(labelOf(t.source, AuditEventLabels.actors)), dir), term(t.actorTokenId, dir, NullsLast))
      case AuditSortField.Source => Vector(term(collateC(t.source), dir))
    }
    val tiebreak: Vector[(Node, Ordering)] =
      if (sort.field == AuditSortField.CreatedAt) Vector(term(t.id, Desc))
      else Vector(term(t.createdAt, Desc), term(t.id, Desc))
    new Ordered(primary ++ tiebreak)
  }
}
