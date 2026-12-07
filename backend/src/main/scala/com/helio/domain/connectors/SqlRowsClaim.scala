package com.helio.domain.connectors

/** HEL-2000 D2: where a SQL read that is NOT part of an engine loader unit takes its own request-bound unit from. The driver still creates, claims and
 *  closes that unit itself (HEL-1987 C1: the claim is the only waiting acquisition, taken while the unit holds nothing); this value only says which pool
 *  it claims from and how long it may wait. `budget` is a factory, so the deadline starts when the read starts, exactly as `ClaimBudget.request()` did
 *  when it was hard-coded. Production passes [[SqlRowsClaim.default]]; a spec injects a small pool and a short budget. */
final case class SqlRowsClaim(pool: WeightedReadPool, budget: () => ClaimBudget) {

  /** The unit one direct read owns: opened here, closed by the driver when the read ends. */
  private[connectors] def newUnit(): RowsHold = new RowsHold(pool, budget())
}

object SqlRowsClaim {
  val default: SqlRowsClaim = SqlRowsClaim(SourceRowsPool.shared, () => ClaimBudget.request())
}
