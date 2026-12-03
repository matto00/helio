package com.helio.domain.engine

import com.helio.domain.engine.PipelineAnalyzeService.PipelineStepInput

/** The field, step and base-schema fixtures shared by the PipelineAnalyzeService specs. */
object PipelineAnalyzeServiceTestSupport {

  def field(name: String, t: String): SchemaField = SchemaField(name, t)

  def step(op: String, config: String, position: Int = 0): PipelineStepInput =
    PipelineStepInput(id = s"step-$position", position = position, op = op, config = config)

  val baseSchema: Vector[SchemaField] = Vector(
    field("order_id",   "string"),
    field("amount",     "float"),
    field("created_at", "string")
  )
}
