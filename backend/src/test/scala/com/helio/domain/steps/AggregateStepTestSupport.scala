package com.helio.domain.steps

/** Test helpers shared by the AggregateStep specs. */
object AggregateStepTestSupport {

  def agg(alias: String, fn: String, field: String): Aggregation =
    Aggregation(alias, fn, field)

  def pct(alias: String, field: String, p: Double): Aggregation =
    Aggregation(alias, "percentile", field, Some(p))

  def vals(field: String, values: Any*): Seq[Map[String, Any]] =
    values.map(v => Map[String, Any](field -> v))

  def one(rows: Seq[Map[String, Any]], a: Aggregation): Any =
    apply(rows, Vector.empty, Vector(a)).head(a.alias)

  def groupField(name: String): AggregateField =
    AggregateField(name, "string")

  def cfg(
      groupBy: Vector[AggregateField],
      aggregations: Vector[Aggregation]
  ): AggregateConfig =
    AggregateConfig(groupBy, aggregations)

  def apply(
      rows: Seq[Map[String, Any]],
      groupBy: Vector[AggregateField],
      aggregations: Vector[Aggregation]
  ): Seq[Map[String, Any]] =
    AggregateStep.apply(rows, cfg(groupBy, aggregations))

}
