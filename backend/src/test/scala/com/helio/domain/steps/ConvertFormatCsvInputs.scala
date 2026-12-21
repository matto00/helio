package com.helio.domain.steps

import scala.util.{Failure, Success, Try}

/** The csv -> json inputs whose outcome (the JSON, or the exact failure text) must not change when the CSV scan stops storing fields past
 *  the header's width. The expected outcomes in `ConvertFormatCsvTableSpec` were generated from the code before that change. */
object ConvertFormatCsvInputs {

  /** `budget` is (max characters of one value, running-total limit in bytes) of the draft preview, if any. */
  final case class Input(name: String, csv: String, budget: Option[(Int, Long)] = None)

  val all: Vector[Input] = Vector(
    Input("even rows", "a,b\n1,2\n3,4"),
    Input("header only", "a,b\n"),
    Input("empty text", ""),
    Input("crlf, short second row", "a,b\r\n1,2\r\n3\r\n"),
    Input("one wide row", "a,b\n1,2,3\n4,5"),
    Input("first uneven row wins, later ones ignored", "a,b\n1,2,3,4\n5,6,7\n8"),
    Input("a short row", "a,b\n1\n3,4"),
    Input("uneven row with no final newline", "a,b\n1,2,3"),
    Input("blank line is a one-field row", "a,b\n\n1,2"),
    Input("empty header name beats an uneven row", "a,,b\n1,2,3"),
    Input("duplicate header beats an uneven row", "a,a\n1,2,3"),
    Input("unterminated quote after an uneven row", "a,b\n1,2,3\n\"never closes"),
    Input("unterminated quote inside a field past the width", "a,b\n1,2,\"never closes,x"),
    Input("unterminated quote in the header", "\"a,b\n1,2"),
    Input("quoted field past the width holds a comma", "a,b\n1,2,\"x,y\",z\n3,4"),
    Input("quoted field past the width holds a newline", "a,b\n1,2,\"x\ny\"\n3,4"),
    Input("quote in the middle of a field past the width", "a,b\n1,2,x\"y,z"),
    Input("empty quoted field then a quote reopens, past the width", "a,b\n1,2,\"\"\"x,y\n3,4"),
    Input("doubled quotes inside a quoted field past the width", "a,b\n1,2,\"he said \"\"hi\"\"\",z"),
    Input("uneven row after a closed quote that starts mid-field", "a,b\nx\"y,2,3\n4,5"),
    Input("budget over the cap beats an uneven row", "a,b\n1,2,3\n" + ("x" * 50 + "," + "y" * 50 + "\n") * 3, Some((100, 1000000L))),
    Input("budget passes, uneven row fails", "a,b\n1,2,3\n4,5", Some((1000, 1000000L))),
    Input("budget over the cap from fields past the width", "a,b\n" + ("z," * 100) + "z\n", Some((100, 1000000L))),
    Input("budget running total, even rows", "a,b\n" + ("1,2\n" * 50), Some((10000, 100L)))
  )

  /** The outcome as text: `OK <json>` or `FAIL <exception class>: <message>`. */
  def outcome(input: Input): String = {
    val cfg    = ConvertFormatConfig("content", "csv", "json", "out")
    val budget = input.budget.map { case (maxChars, limit) => new StringBudget(maxChars, limit) }
    Try(ConvertFormatStep.apply(Seq(Map[String, Any]("content" -> input.csv)), cfg, budget)) match {
      case Success(rows)    => "OK " + rows.head("out")
      case Failure(failure) => s"FAIL ${failure.getClass.getSimpleName}: ${failure.getMessage}"
    }
  }
}
