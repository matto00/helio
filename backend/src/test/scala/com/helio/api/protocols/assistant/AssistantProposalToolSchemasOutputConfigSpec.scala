package com.helio.api.protocols.assistant

import com.helio.api.protocols.assistant.AssistantProtocol
import com.helio.api.protocols.patchsets.PatchSetProtocol
import com.helio.api.protocols.proposals.CombinedProposalProtocol
import com.helio.domain.model.OutputKind
import com.helio.services.pipelines.OutputConfigValidation
import com.helio.services.proposals.ProposalPanelSupport
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._
import java.nio.file.{Files, Paths}

/** HEL-1976: the Output config surfaces, worked examples and deprecated panel fields (same subjects as the original [[AssistantProposalToolSchemasSpec]]); shared setup in [[AssistantProposalToolSchemasSupport]]. */
class AssistantProposalToolSchemasOutputConfigSpec
    extends AnyWordSpec
    with Matchers
    with CombinedProposalProtocol
    with PatchSetProtocol
    with AssistantProposalToolSchemasSupport {

  // HEL-1313 task 4.7: every in-app surface that lets Claude write Output config carries the validator's
  // key table (one KeysDoc string) on the Output config / patch description ITSELF.
  private def descriptionAt(json: JsValue, path: String*): String =
    path.foldLeft(json)((node, key) => node.asJsObject.fields.getOrElse(key, fail(s"no '$key' on the way to ${path.mkString(".")}")))
      .asJsObject.fields("description").convertTo[String]

  private def findFirst(json: JsValue, key: String): Option[JsValue] = json match {
    case o: JsObject => o.fields.get(key).collect { case v: JsObject if v.fields.contains("items") => v: JsValue }.orElse(o.fields.values.view.flatMap(findFirst(_, key)).headOption)
    case a: JsArray  => a.elements.view.flatMap(findFirst(_, key)).headOption
    case _           => None
  }

  private def assertListsEveryKindAndShape(doc: String): Unit = {
    OutputConfigValidation.KnownKeys.values.flatten.foreach(k => doc should include(k))
    doc should include("{ groupBy, agg, yField }")
    doc should include("{ agg }")
    doc should include("{ value, agg }")
  }

  "the Output config surfaces" should {
    Seq("propose_pipeline", "propose_combined").foreach { tool =>
      s"document every kind's keys and both aggregation shapes on $tool's Output config" in {
        val schema = AssistantProtocol.assistantTools.find(_.name == tool).get.inputSchema
        val outputs = findFirst(schema, "outputs").getOrElse(fail("no outputs property"))
        val doc = descriptionAt(outputs, "items", "properties", "config")
        doc should include(OutputConfigValidation.KeysDoc)
        assertListsEveryKindAndShape(doc)
      }
    }

    // HEL-1779 (RED on main): the proposal tools offer exactly the canonical kinds, insight included.
    Seq("propose_pipeline", "propose_combined").foreach { tool =>
      s"offer exactly OutputKind.all (insight included) as $tool's Output kind enum, and state the new-pipeline reads rule" in {
        val schema = AssistantProtocol.assistantTools.find(_.name == tool).get.inputSchema
        val outputs = findFirst(schema, "outputs").getOrElse(fail("no outputs property"))
        val kinds = outputs.asJsObject.fields("items").asJsObject.fields("properties").asJsObject.fields("kind").asJsObject.fields("enum").convertTo[Vector[String]]
        kinds.toSet shouldBe OutputKind.all.map(OutputKind.asString).toSet
        val doc = descriptionAt(outputs, "items", "properties", "config")
        doc should include("a non-empty reads.outputs is rejected")
        doc should include("refresh: \"manual\"")
      }
    }

    "state the existing-pipeline reads.outputs rule on propose_patch_set's edit patch description (HEL-1779, RED on main)" in {
      val schema = AssistantProtocol.assistantTools.find(_.name == "propose_patch_set").get.inputSchema
      val doc = descriptionAt(schema, "properties", "edits", "items", "properties", "patch")
      doc should include("reads.outputs names stored ids")
      doc should include("insight:")
    }

    "document them on propose_patch_set's edit patch description" in {
      val schema = AssistantProtocol.assistantTools.find(_.name == "propose_patch_set").get.inputSchema
      val doc = descriptionAt(schema, "properties", "edits", "items", "properties", "patch")
      doc should include("target.kind \"output\"")
      doc should include(OutputConfigValidation.KeysDoc)
      assertListsEveryKindAndShape(doc)
    }
  }

  // HEL-1390: the worked examples must teach where Output config lives. Aggregation (and every other
  // Output config key) belongs on the Output; a panel bound to an Output carries only `outputId`
  // (`ProposalPanelSupport.buildDataConfig` emits just `{outputId}`), so a config key on an output
  // panel is inert. Driven from `OutputConfigValidation.KnownKeys` so it tracks the validator.
  private val ProposeTools = Vector("propose_dashboard", "propose_pipeline", "propose_combined", "propose_patch_set")

  private def allExamples: Vector[JsValue] = ProposeTools.flatMap(examplesOf)

  private def walk(json: JsValue): Vector[JsValue] = json match {
    case o: JsObject => json +: o.fields.values.toVector.flatMap(walk)
    case a: JsArray  => json +: a.elements.flatMap(walk)
    case _           => Vector(json)
  }

  private def outputPanels: Vector[JsObject] =
    allExamples.flatMap(walk).collect {
      case o: JsObject if o.fields.get("type").contains(JsString("output")) => o
    }

  /** (kind, config) of every Output an example creates (`outputs[]`) or patches (output-targeted edits). */
  private def exampleOutputConfigs: Vector[(String, JsObject)] = {
    val created = allExamples.flatMap(walk).flatMap {
      case o: JsObject =>
        o.fields.get("outputs").toVector.flatMap {
          case JsArray(els) =>
            els.collect { case out: JsObject =>
              val kind = out.fields("kind").convertTo[String]
              kind -> out.fields.get("config").collect { case c: JsObject => c }.getOrElse(JsObject.empty)
            }
          case _ => Vector.empty
        }
      case _ => Vector.empty
    }
    val patched = allExamples.flatMap(walk).collect {
      case o: JsObject if o.fields.get("target").exists(_.asJsObject.fields.get("kind").contains(JsString("output"))) =>
        "output" -> o.fields.get("patch").flatMap(_.asJsObject.fields.get("config")).collect { case c: JsObject => c }.getOrElse(JsObject.empty)
    }
    created ++ patched
  }

  "the propose_* worked examples (HEL-1390)" should {
    "find at least one output panel and one Output, so the checks below cannot pass vacuously" in {
      outputPanels should not be empty
      exampleOutputConfigs should not be empty
    }

    "never put an Output config key on an output panel" in {
      val configKeys = OutputConfigValidation.KnownKeys.values.flatten.toSet
      outputPanels.foreach { panel =>
        val offending = panel.fields.keySet.intersect(configKeys)
        withClue(s"output panel '${panel.fields.get("title")}' carries Output config key(s) ${offending.mkString(", ")}: ") {
          offending shouldBe empty
        }
      }
    }

    "give every example Output a config that passes OutputConfigValidation.validateConfig for its kind" in {
      exampleOutputConfigs.foreach { case (kindName, config) =>
        // An output-targeted patch edit names no kind, so it must validate for at least one.
        val kinds = OutputKind.fromString(kindName).toOption.toVector match {
          case Vector() => OutputConfigValidation.KnownKeys.keys.toVector
          case known    => known
        }
        withClue(s"example $kindName Output config $config: ") {
          kinds.exists(k => OutputConfigValidation.validateConfig(k, config, JsObject.empty).isRight) shouldBe true
        }
      }
    }

    "show aggregation on at least one example Output's config" in {
      val aggregations = exampleOutputConfigs.flatMap(_._2.fields.get("aggregation"))
      aggregations.filterNot(_ == JsNull) should not be empty
    }
  }

  // HEL-1440: the four inert panel-level fields are marked deprecated on both the assistant tool schema and the
  // dashboard proposal JSON schema file, and nothing else on a ProposalPanel is.
  "ProposalPanel's deprecated panel-level fields" should {
    val Deprecated = Set("fieldMapping", "aggregation", "label", "unit")

    def deprecatedIn(props: JsObject): Set[String] =
      props.fields.collect { case (name, v: JsObject) if v.fields.get("deprecated").contains(JsTrue) => name }.toSet

    def panelProps(panelSchema: JsValue): JsObject = panelSchema.asJsObject.fields("properties").asJsObject

    def assertMarked(props: JsObject): Unit = {
      deprecatedIn(props) shouldBe Deprecated
      Deprecated.foreach { name =>
        val description = props.fields(name).asJsObject.fields("description").convertTo[String]
        withClue(s"$name description: ") {
          description should include("Deprecated and ignored")
          description should include("Output's `config`")
        }
      }
    }

    "be deprecated with a description on the propose_dashboard tool schema, and no other property is" in {
      val schema = AssistantProtocol.assistantTools.find(_.name == "propose_dashboard").getOrElse(fail("no propose_dashboard")).inputSchema
      val panel = schema.asJsObject.fields("properties").asJsObject.fields("panels").asJsObject.fields("items")
      assertMarked(panelProps(panel))
    }

    "be deprecated with a description in schemas/dashboards/dashboard-proposal.schema.json, and no other property is" in {
      val path = Seq("schemas", "../schemas", "../../schemas").map(Paths.get(_, "dashboards", "dashboard-proposal.schema.json")).find(Files.exists(_))
        .getOrElse(fail("dashboard-proposal.schema.json not found from the test working directory"))
      val doc = new String(Files.readAllBytes(path), "UTF-8").parseJson.asJsObject
      assertMarked(panelProps(doc.fields("$defs").asJsObject.fields("ProposalPanel")))
    }
  }
}
