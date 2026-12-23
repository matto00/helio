package com.helio.domain.steps

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

/** HEL-2221 AC4: the `outputSchema` duplicate-name message lists repeats in the order each name is first repeated, as `diff(distinct).distinct` always did
 *  (not sorted), so an ordinary request's message is unchanged. */
class AnalyzeWithAiDuplicateOrderSpec extends AnyWordSpec with Matchers {

  private def config(names: String*): AnalyzeWithAiConfig =
    AnalyzeWithAiConfig("input", "do it", names.map(AnalyzeWithAiOutputField(_, "string")).toVector)

  "AnalyzeWithAiConfig.validate" should {
    "list duplicate output names in first-repeat order" in {
      AnalyzeWithAiConfig.validate(config("b", "a", "b", "a")).get should include("duplicate(s): b, a")
      AnalyzeWithAiConfig.validate(config("z", "y", "x", "y", "z")).get should include("duplicate(s): y, z")
    }
  }
}
