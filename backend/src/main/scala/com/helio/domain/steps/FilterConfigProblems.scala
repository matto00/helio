package com.helio.domain.steps

import spray.json._

import scala.util.Try

/** HEL-1766 D2/D3: the one predicate for "a `filter` config the write surfaces reject", shared by
 *  [[FilterStep.companion]]`.writeConfigProblem` (write-only) and the non-blocking `invalid-filter-config` analyze
 *  warning, so the two can never disagree about what is invalid.
 *
 *  Every message is built from our own vocabulary only: it names a field PATH (`conditions[i].operator`), never echoes a
 *  request key or value, and echoes an operator token only when it is short and printable (HEL-1924/HEL-1937).
 *  Drafts stay valid: empty `conditions`, a missing `combinator`, an empty `field`, a unary operator with no `value`. */
object FilterConfigProblems {

  private val AllowedTopLevelKeys: Set[String] = Set("combinator", "conditions")
  /** The flat shape's keys: our own vocabulary, so naming them leaks nothing the caller did not get from the docs. */
  private val ConditionKeys: Set[String] = Set("field", "operator", "value")
  private val MaxEchoedOperator = 32
  /** The only characters an unsupported operator token may be reflected with: letters, digits, space and plain operator
   *  punctuation. Never markup (`<>"'` or a backtick) or a control character, even in a short token. */
  private val EchoableOperator = "[A-Za-z0-9_ .=!+*/%&|~^:-]+"
  private val Shape             = "{combinator, conditions: [{field, operator, value}]}"

  /** `None` when `raw` is acceptable (or not a JSON object, which `validateRawConfig` already reports). */
  def problem(raw: String): Option[String] =
    Try(raw.parseJson).toOption.collect { case o: JsObject => o }.flatMap(problemOf)

  /** The field path the problem is about (`conditions[1].operator`, or the whole config), for the analyze warning. */
  def problemOf(obj: JsObject): Option[String] =
    unexpectedKeys(obj).orElse(obj.fields.get("conditions").collect { case JsArray(items) => items }.flatMap(conditionProblem))

  private def unexpectedKeys(obj: JsObject): Option[String] = {
    val extra = obj.fields.keySet.diff(AllowedTopLevelKeys)
    if (extra.isEmpty) None
    else if (extra.exists(ConditionKeys.contains))
      Some(s"Invalid 'filter' config: it must be $Shape; ${extra.filter(ConditionKeys.contains).toVector.sorted.map(k => s"`$k`").mkString(", ")} belong inside conditions[]")
    else Some(s"Invalid 'filter' config: it must be $Shape; ${extra.size} unexpected top-level key(s)")
  }

  private def conditionProblem(items: Vector[JsValue]): Option[String] =
    items.zipWithIndex.collectFirst(Function.unlift { case (item, i) => item match {
      case c: JsObject =>
        c.fields.get("operator") match {
          case Some(JsString(op)) if FilterStep.SupportedOperators.contains(op) => None
          case Some(JsString(op)) => Some(unsupported(i, op))
          case _                  => Some(s"Invalid 'filter' config: conditions[$i].operator is required; supported operators: $operators")
        }
      case _ => None
    }})

  private def operators: String = FilterStep.SupportedOperators.mkString(", ")

  private def unsupported(i: Int, op: String): String = {
    val token = if (op.nonEmpty && op.length <= MaxEchoedOperator && op.matches(EchoableOperator)) s" '$op'" else ""
    s"Invalid 'filter' config: conditions[$i].operator$token is not supported; supported operators: $operators"
  }
}
