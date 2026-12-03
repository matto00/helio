package com.helio.domain.engine

import spray.json._

/** The row builder shared by the ExpressionEvaluator specs. */
object ExpressionEvaluatorTestSupport {

  def row(pairs: (String, JsValue)*): Map[String, JsValue] = pairs.toMap
}
