package com.helio.api.protocols.assistant

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Paths}

/** HEL-1983: pins the five assistant `propose_*` / `test_connection` tools and the two Insight reads docs byte for byte.
 *  The text is sent to the model, so a refactor of `AssistantProposalToolSchemas` (or the helper objects it is split
 *  into) must leave every name, description and serialized input schema exactly as it was.
 *
 *  An INTENDED schema change (HEL-2011 added `tlsMode`) regenerates the fixture from HEAD with `HELIO_GOLDEN_WRITE`, and the
 *  reviewed fixture diff must show only the intended text.
 *
 *  The fixture was generated from the base tree (the commit before the split), never from the head. To regenerate it
 *  after a merge from main, check out the merge base in a detached worktree and run this spec there with
 *  `HELIO_GOLDEN_WRITE=<absolute fixture path>`; it then rewrites the file before comparing (run `npx prettier --write` on it afterwards: the format check covers it). */
class AssistantProposalToolSchemasGoldenSpec extends AnyWordSpec with Matchers {

  private val FixtureResource = "/assistant/proposal-tool-schemas-golden.json"

  private def current: JsObject = JsObject(
    "tools" -> JsArray(
      AssistantProtocol.assistantTools.map { t =>
        JsObject(
          "name"        -> JsString(t.name),
          "description" -> JsString(t.description),
          "inputSchema" -> JsString(t.inputSchema.compactPrint)
        )
      }
    ),
    "insightNewPipelineReadsDoc"      -> JsString(AssistantProtocol.InsightNewPipelineReadsDoc),
    "insightExistingPipelineReadsDoc" -> JsString(AssistantProtocol.InsightExistingPipelineReadsDoc)
  )

  sys.env.get("HELIO_GOLDEN_WRITE").foreach { path =>
    Files.write(Paths.get(path), (current.prettyPrint + "\n").getBytes(StandardCharsets.UTF_8))
  }

  private lazy val golden: JsObject = {
    val in = getClass.getResourceAsStream(FixtureResource)
    require(in != null, s"missing golden fixture $FixtureResource")
    try new String(in.readAllBytes(), StandardCharsets.UTF_8).parseJson.asJsObject
    finally in.close()
  }

  private val toolNames =
    Vector("test_connection", "propose_dashboard", "propose_pipeline", "propose_combined", "propose_patch_set")

  "the assistant tool schemas" should {
    "expose exactly the five golden tools in order" in {
      AssistantProtocol.assistantTools.map(_.name).filter(toolNames.contains) shouldBe toolNames
      golden.fields("tools").asInstanceOf[JsArray].elements.map(_.asJsObject).map(_.fields("name")) shouldBe
        AssistantProtocol.assistantTools.map(t => JsString(t.name))
    }

    toolNames.foreach { name =>
      s"keep $name's description and serialized input schema byte-identical" in {
        val expected = golden.fields("tools").asInstanceOf[JsArray].elements.map(_.asJsObject).find(_.fields("name") == JsString(name))
        val actual   = current.fields("tools").asInstanceOf[JsArray].elements.map(_.asJsObject).find(_.fields("name") == JsString(name))
        withClue(s"$name present in golden: ")(expected should not be empty)
        withClue(s"$name present in head: ")(actual should not be empty)
        actual.get.fields("description") shouldBe expected.get.fields("description")
        actual.get.fields("inputSchema") shouldBe expected.get.fields("inputSchema")
      }
    }

    "keep the two Insight reads docs byte-identical" in {
      current.fields("insightNewPipelineReadsDoc") shouldBe golden.fields("insightNewPipelineReadsDoc")
      current.fields("insightExistingPipelineReadsDoc") shouldBe golden.fields("insightExistingPipelineReadsDoc")
    }
  }
}
