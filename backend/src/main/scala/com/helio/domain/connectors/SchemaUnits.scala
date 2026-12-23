package com.helio.domain.connectors

import scala.concurrent.duration.FiniteDuration
import scala.concurrent.{ExecutionContext, Future}
import scala.util.control.NonFatal

/** HEL-2215 D3/D3a: where a route or service gets the request-scoped [[SchemaUnit]] it hands the REQUIRED-parameter entry points. Production uses
 *  [[SchemaUnits.production]] (the shared source rows pool, the per-user slots); a spec injects its own small pool.
 *  Every opener takes the request's [[RequestWindow]] (default: the call is the request's entry); a caller that opens late passes the window it captured at
 *  its own entry, so the unit's up-front wait is counted from the request's start (D3). */
final class SchemaUnits(pool: WeightedReadPool, slots: PrincipalSlots, maxOpen: FiniteDuration = SchemaUnit.MaxOpen) {

  /** A new unit for `principal` (the calling user), with its own sibling registry unless the request already has one (D3e). */
  def open(principal: String, siblings: SchemaSiblings = new SchemaSiblings, window: RequestWindow = RequestWindow.starting()): SchemaUnit =
    new SchemaUnit(pool, principal, slots, siblings, window = window, maxOpen = maxOpen)

  /** A unit that lives for `f`'s future and is closed when it completes (or fails), on every outcome.
   *  Work-scoped callers (the validate, analyze, create-pipeline and chat routes) use it as is. Response-held routes use the `schemaHold` directive
   *  instead, which keeps the unit until the response has been written (HEL-2215 D4). */
  def scoped[A](principal: String, window: RequestWindow = RequestWindow.starting())(f: SchemaUnit => Future[A]): Future[A] =
    scopedIn(principal, new SchemaSiblings, window)(f)

  /** [[scoped]] for a request whose tool calls run concurrently: every unit of the request shares `siblings` (D3e). */
  def scopedIn[A](principal: String, siblings: SchemaSiblings, window: RequestWindow)(f: SchemaUnit => Future[A]): Future[A] = {
    val unit = open(principal, siblings, window)
    val run  = try f(unit) catch { case NonFatal(e) => Future.failed(e) }
    run.transform { r => unit.close(); r }(ExecutionContext.parasitic) // closing a unit only returns capacity: no blocking work
  }
}

object SchemaUnits {
  lazy val production: SchemaUnits = new SchemaUnits(SourceRowsPool.shared, SchemaUnit.userSlots)
}
