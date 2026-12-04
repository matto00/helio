package com.helio.domain.panels

import spray.json.{JsNull, JsNumber, JsObject, JsString, JsValue, JsBoolean}

/** HEL-1951: the accepted shape of an Output's `config.chartOptions`, the keys and value types the product reads
 *  (frontend `ChartTypeOptionsMap`), per chart type. One table; `validate` is called by `OutputConfigValidation` so every
 *  write path inherits it, and the `KeysDoc` sentence, the request schemas and the helio-mcp description are checked
 *  against it. Pure; no I/O.
 *
 *  Messages name paths from this vocabulary only, echo an unknown key only when it is a short plain identifier, and never
 *  echo a request value (HEL-1924, HEL-1937). Tolerance rule: a path re-sent with the value already stored is not judged,
 *  so stored Outputs holding unknown keys keep loading, updating and rolling back. */
object ChartOptionsRules {

  sealed trait Rule { def problem: String }
  case object Bool extends Rule { val problem = "must be a boolean (or null)" }
  case object Text extends Rule { val problem = "must be a string (or null)" }
  final case class OneOf(values: Vector[String]) extends Rule { def problem = s"must be one of ${values.mkString(", ")} (or null)" }
  final case class Num(min: Int, max: Int, whole: Boolean) extends Rule {
    def problem = s"must be a ${if (whole) "whole number" else "number"} from $min to $max (or null)"
  }

  /** Entry (chart type) -> option -> rule, in display order. `heatmap` has no options, so it is not an entry. */
  val Entries: Vector[(String, Vector[(String, Rule)])] = Vector(
    "line"      -> Vector("smooth" -> Bool, "showPoints" -> Bool, "areaFill" -> Bool),
    "bar"       -> Vector("orientation" -> OneOf(Vector("vertical", "horizontal")), "stacking" -> OneOf(Vector("none", "stacked", "normalized")), "barGapPct" -> Num(0, 100, whole = false)),
    "pie"       -> Vector("donutHolePct" -> Num(0, 90, whole = false), "showPercentLabels" -> Bool),
    "scatter"   -> Vector("sizeField" -> Text, "colorField" -> Text),
    "histogram" -> Vector("binCount" -> Num(2, 100, whole = true))
  )

  val EntryNames: Vector[String] = Entries.map(_._1)

  private val ByEntry: Map[String, Map[String, Rule]] = Entries.map { case (e, opts) => e -> opts.toMap }.toMap
  private val ByEntryOrder: Map[String, Vector[String]] = Entries.map { case (e, opts) => e -> opts.map(_._1) }.toMap

  private val MaxProblems     = 10
  private val SafeKey         = "[A-Za-z][A-Za-z0-9_]{0,31}".r
  private val Placeholder     = "<unknown key>"
  private val MinPrefix       = 5
  private val MaxDistance     = 2

  /** The sentence `OutputConfigValidation.KeysDoc` carries, built from the table so it cannot drift. */
  val Doc: String = {
    val per = Entries.map { case (e, opts) =>
      val described = opts.map { case (k, r) => s"$k ${describe(r)}" }.mkString(", ")
      s"$e { $described }"
    }.mkString("; ")
    s"chartOptions is an object (or null) of per-chart-type entries, each an object (or null) and every value optional/null: $per. " +
      "Any other chartOptions entry or option is rejected with 400 naming its path (chartOptions.<type>.<option>)."
  }

  private def describe(r: Rule): String = r match {
    case Bool          => "(boolean)"
    case Text          => "(string)"
    case OneOf(values) => s"(one of ${values.mkString("/")})"
    case Num(lo, hi, whole) => s"(${if (whole) "whole number" else "number"} $lo to $hi)"
  }

  /** `written` / `stored` are whole Output configs. Right when `written` carries no `chartOptions` or every path it
   *  introduces or changes is accepted. */
  def validate(written: JsObject, stored: JsObject): Either[String, Unit] =
    written.fields.get("chartOptions") match {
      case None | Some(JsNull) => Right(())
      case Some(o: JsObject) =>
        val storedOpts = stored.fields.get("chartOptions").collect { case so: JsObject => so }
        if (stored.fields.get("chartOptions").contains(o)) Right(())
        else {
          val problems = judgeEntries(o, storedOpts).sortBy(_._1)
          if (problems.isEmpty) Right(())
          else {
            val shown = problems.take(MaxProblems).map { case (path, msg) => s"$path $msg" }
            val more  = problems.size - shown.size
            Left(s"Invalid chartOptions: ${shown.mkString("; ")}${if (more > 0) s"; and $more more" else ""}")
          }
        }
      case Some(_) =>
        if (stored.fields.get("chartOptions") == written.fields.get("chartOptions")) Right(())
        else Left("Invalid chartOptions: chartOptions must be an object (or null)")
    }

  private def judgeEntries(o: JsObject, storedOpts: Option[JsObject]): Vector[(String, String)] =
    o.fields.toVector.flatMap { case (entry, value) =>
      val path       = s"chartOptions.${segment(entry)}"
      val storedHere = storedOpts.flatMap(_.fields.get(entry))
      if (storedHere.contains(value)) Vector.empty
      else ByEntry.get(entry) match {
        case Some(rules) =>
          value match {
            case JsNull       => Vector.empty
            case v: JsObject  => judgeOptions(entry, path, rules, v, storedHere.collect { case so: JsObject => so })
            case _            => Vector(path -> "must be an object (or null)")
          }
        case None =>
          if (value == JsNull && storedHere.isDefined) Vector.empty
          else Vector(path -> s"is not a chartOptions entry (entries: ${EntryNames.mkString(", ")})${suggestion(entry, EntryNames)}")
      }
    }

  private def judgeOptions(entry: String, path: String, rules: Map[String, Rule], v: JsObject, storedEntry: Option[JsObject]): Vector[(String, String)] =
    v.fields.toVector.flatMap { case (key, value) =>
      val keyPath    = s"$path.${segment(key)}"
      val storedHere = storedEntry.flatMap(_.fields.get(key))
      if (storedHere.contains(value)) Vector.empty
      else rules.get(key) match {
        case Some(rule) => if (accepts(rule, value)) Vector.empty else Vector(keyPath -> rule.problem)
        case None =>
          if (value == JsNull && storedHere.isDefined) Vector.empty
          else {
            val names = ByEntry(entry).keys.toVector.sorted
            Vector(keyPath -> s"is not a $entry option ($entry options: ${ByEntryOrder(entry).mkString(", ")})${suggestion(key, names)}")
          }
      }
    }

  private def accepts(rule: Rule, value: JsValue): Boolean = (rule, value) match {
    case (_, JsNull)                      => true
    case (Bool, _: JsBoolean)             => true
    case (Text, _: JsString)              => true
    case (OneOf(values), JsString(s))     => values.contains(s)
    case (Num(lo, hi, whole), JsNumber(n)) => n >= lo && n <= hi && (!whole || n.isWhole)
    case _                                => false
  }

  /** A short plain identifier is echoed; anything else (free text) prints as a fixed placeholder. */
  private def segment(key: String): String = if (SafeKey.matches(key)) key else Placeholder

  /** `; did you mean <known>?` when a known name shares a case-insensitive prefix of at least 5 characters with `key` or
   *  is within edit distance 2 of it (ties: nearest first, then alphabetical). Only a safe identifier is compared. */
  private def suggestion(key: String, known: Vector[String]): String =
    if (!SafeKey.matches(key)) ""
    else {
      val lower = key.toLowerCase
      known.sorted
        .filter(k => commonPrefix(k.toLowerCase, lower) >= MinPrefix || distance(k.toLowerCase, lower) <= MaxDistance)
        .sortBy(k => distance(k.toLowerCase, lower)).headOption
        .map(k => s", did you mean $k?").getOrElse("")
    }

  private def commonPrefix(a: String, b: String): Int = a.zip(b).takeWhile { case (x, y) => x == y }.size

  private def distance(a: String, b: String): Int = {
    val prev = Array.tabulate(b.length + 1)(identity)
    for (i <- 1 to a.length) {
      var diag = prev(0)
      prev(0) = i
      for (j <- 1 to b.length) {
        val up = prev(j)
        prev(j) = math.min(math.min(prev(j) + 1, prev(j - 1) + 1), diag + (if (a(i - 1) == b(j - 1)) 0 else 1))
        diag = up
      }
    }
    prev(b.length)
  }
}
