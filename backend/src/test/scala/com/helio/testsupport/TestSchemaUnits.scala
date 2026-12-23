package com.helio.testsupport

import com.helio.domain.connectors.{PrincipalSlots, SchemaUnit, SchemaUnits, WeightedReadPool}
import com.helio.domain.engine.SourceReadLimits

/** HEL-2215: the schema unit a spec hands the REQUIRED-parameter service entry points when it is not about the unit. Each call is a fresh unit
 *  over a private, production-sized rows pool with generous per-user slots, so it never touches the shared pool and never leaks a slot. */
object TestSchemaUnits {

  /** A unit factory over its own pool of `capacity` bytes. */
  def units(capacity: Long = SourceReadLimits.SourceRowsPoolBytes, slots: Int = 1000): SchemaUnits =
    new SchemaUnits(new WeightedReadPool(capacity), new PrincipalSlots(slots))

  /** A fresh, unopened unit (a spec that runs no REST inference never opens it) over its OWN private pool: `SchemaUnits` takes its pool strictly, so the
   *  private pool is stated here, once per call, and never shared between two specs' units. */
  def unit(principal: String = "test-user"): SchemaUnit = units().open(principal)
}
