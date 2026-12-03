package com.helio.domain.engine

import com.helio.domain.engine.AnalyzeSchemaWarnings.Warning
import com.helio.domain.engine.PipelineAnalyzeService.NodeStepInput

/** Builders and field-code constants shared by the AnalyzeSchemaWarnings specs. */
object AnalyzeSchemaWarningsTestSupport {

  def f(name: String, t: String = "string"): SchemaField = SchemaField(name, t)

  def node(
      id: String,
      parent: Option[String],
      pos: Int,
      op: String,
      config: String,
      root: Option[String] = Some("L"),
      enabled: Boolean = true
  ): NodeStepInput = NodeStepInput(id, parent, pos, op, config, root, enabled)

  def warnings(
      steps: Vector[NodeStepInput],
      roots: Map[String, Vector[SchemaField]],
      secondary: Map[String, Vector[SchemaField]] = Map.empty
  ): Vector[Warning] = {
    val projections = PipelineAnalyzeService.analyzeNodes(steps, roots, secondary)
    AnalyzeSchemaWarnings.compute(steps, projections, secondary)
  }

  def codes(ws: Vector[Warning]): Vector[(String, String)] = ws.map(w => w.stepId -> w.code)

  val Missing = AnalyzeSchemaWarnings.FieldNotInInputSchema
  val TypeMismatch = AnalyzeSchemaWarnings.JoinKeyTypeMismatch
  val Renamed = AnalyzeSchemaWarnings.JoinColumnRenamed

  def laneJoin(
      leftCols: Vector[SchemaField],
      rightCols: Vector[SchemaField],
      key: String = "id",
      leftPrefix: Vector[NodeStepInput] = Vector.empty
  ): (Vector[NodeStepInput], Map[String, Vector[SchemaField]]) = {
    val rightLane = node("laneR", None, 1, "rename", """{"renames":{}}""", root = Some("R"))
    val leftLane = node("laneL", None, 0, "rename", """{"renames":{}}""", root = Some("L"))
    val chain = leftLane +: leftPrefix
    val tailId = chain.last.id
    val join = node("join", Some(tailId), 10, "join",
      s"""{"joinKey":"$key","joinType":"inner","secondaryInput":{"kind":"lane","stepId":"laneR"}}""")
    (chain :+ rightLane :+ join, Map("L" -> leftCols, "R" -> rightCols))
  }
}
