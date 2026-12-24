package com.helio.api.routes

import com.helio.api.protocols.panels.PanelCapabilityColumnResponse
import com.helio.api.protocols.pipelines._
import com.helio.domain.engine.PipelineAnalyzeService.AnalyzedStep
import com.helio.domain.engine.SchemaField
import com.helio.domain.model.{DataFieldType, OutputKind, TypeChangedColumn}
import com.helio.domain.panels.{OutputBindingSpec, SlotEligibility}
import com.helio.services.pipelines.{ContextPipelineAnalysis, NodeSchema, PipelineAnalysis, PipelineNodeReads, ProposalAnalysis, RootSchema}
import spray.json._

import java.util.UUID

/** HEL-2239 D4: the shells of the four analysis responses. Each is the real response written by its own format with every column list EMPTY, then each
 *  array replaced by a marker; the lists are written from the vectors the analysis holds, with the real element formats. So the body is byte for byte
 *  what writing the whole response would give, and no per-column object, JSON tree or String of a list exists. */
object AnalysisShells extends SchemaShellBuilder(() => SchemaShell.TokenPrefix + UUID.randomUUID().toString.replace("-", "")) {

  /** `GET /api/pipelines/:id/analyze`. */
  def full(a: PipelineAnalysis): SchemaShell = {
    val arrays = new Arrays
    val response = PipelineAnalyzeResponse(
      id                = a.id,
      name              = a.name,
      sourceSchemas     = a.roots.map(emptyRoot),
      steps             = a.steps.map(emptyStep(_, a.describe)),
      sourceSchemaDrift = a.drift.map(_ => SourceSchemaDriftResponse(Vector.empty, Vector.empty, Vector.empty)),
      costVerdict       = a.costVerdict,
      warnings          = a.warnings,
      callerRole        = a.callerRole
    )
    val base    = pipelineAnalyzeResponseFormat.write(response)
    val rooted  = update(base, "sourceSchemas")(arrays.roots(_, a.roots))
    val stepped = update(rooted, "steps")(arrays.steps(_, a.steps))
    val json = a.drift.fold(stepped) { drift =>
      update(stepped, "sourceSchemaDrift") { empty =>
        val added   = arrays.put(empty, "addedColumns", columns(drift.addedColumns))
        val removed = arrays.put(added, "removedColumns", columns(drift.removedColumns))
        arrays.put(removed, "typeChangedColumns", typeChanges(drift.typeChangedColumns))
      }
    }
    SchemaShell(json, arrays.result).checked
  }

  /** `POST /api/pipelines/analyze-proposal`. */
  def proposal(a: ProposalAnalysis): SchemaShell = {
    val arrays = new Arrays
    val response = PipelineAnalyzeProposalResponse(
      sourceSchemas = a.roots.map(emptyRoot),
      steps         = a.steps.map(emptyStep(_, a.describe)),
      outputs       = a.outputs,
      warnings      = a.warnings
    )
    val rooted = update(pipelineAnalyzeProposalResponseFormat.write(response), "sourceSchemas")(arrays.roots(_, a.roots))
    val json   = update(rooted, "steps")(arrays.steps(_, a.steps))
    SchemaShell(json, arrays.result).checked
  }

  /** `GET /api/pipelines/context-analyze`. */
  def context(items: Vector[ContextPipelineAnalysis]): SchemaShell = {
    val arrays = new Arrays
    val response = PipelineContextAnalyzeResponse(items.map(i => PipelineContextAnalyzeItem(i.id, i.steps.map(emptyStep(_, i.describe)), i.warnings)))
    val json = update(pipelineContextAnalyzeResponseFormat.write(response), "items") {
      case JsArray(elements) => JsArray(elements.zip(items).map { case (element, item) => update(element, "steps")(arrays.steps(_, item.steps)) })
      case other             => other
    }
    SchemaShell(json, arrays.result).checked
  }

  /** `GET /api/pipelines/:id/capabilities`. */
  def capabilities(node: NodeSchema): SchemaShell = {
    val arrays = new Arrays
    val schema = node.columns
    val base   = nodeCapabilitiesResponseFormat.write(PipelineNodeReads.capabilitiesShape(node.stepId, schema))
    val listed = arrays.put(base, "columns", SchemaList(schema, "capability-column")(() => schema.iterator.flatMap(PipelineNodeReads.columnOf))(
      (c: PanelCapabilityColumnResponse) => CompactPrinter(panelCapabilityColumnResponseFormat.write(c))
    ))
    val json = update(listed, "capabilities") { capabilities =>
      OutputBindingSpec.All.foldLeft(capabilities) { (acc, spec) =>
        update(acc, OutputKind.asString(spec.outputKind)) { capability =>
          update(capability, "eligibleColumns") { eligible =>
            spec.allSlots.foldLeft(eligible)((slots, slot) => arrays.put(slots, slot, eligibleNames(schema, spec.eligibilityOf(slot))))
          }
        }
      }
    }
    SchemaShell(json, arrays.result).checked
  }

  private def eligibleNames(columns: Vector[SchemaField], eligibility: SlotEligibility): SchemaList =
    SchemaList(columns, s"eligible-$eligibility")(() =>
      columns.iterator.filter(c => DataFieldType.fromString(c.`type`).exists(SlotEligibility.accepts(eligibility, _)))
    )(c => CompactPrinter(JsString(c.name)))

  private def columns(fields: Vector[SchemaField]): SchemaList =
    SchemaList(fields, "schema-field")(() => fields.iterator)(f => CompactPrinter(schemaFieldResponseFormat.write(SchemaFieldResponse(f.name, f.`type`))))

  private def typeChanges(changes: Vector[TypeChangedColumn]): SchemaList =
    SchemaList(changes, "type-change")(() => changes.iterator)(c =>
      CompactPrinter(typeChangedColumnResponseFormat.write(TypeChangedColumnResponse(c.name, previousType = c.previousType, currentType = c.currentType)))
    )

  private def emptyRoot(root: RootSchema): RootSourceSchemaResponse = RootSourceSchemaResponse(root.rootId, root.dataSourceName, Vector.empty)

  private def emptyStep(step: AnalyzedStep, describe: AnalyzedStep => AnalyzeStepResponse): AnalyzeStepResponse =
    describe(step.copy(inputSchema = Vector.empty, outputSchema = Vector.empty))

  /** The markers of one response, in the order they were put. */
  private final class Arrays {
    private var lists = Vector.empty[(String, SchemaList)]

    def result: Vector[(String, SchemaList)] = lists

    def put(o: JsValue, key: String, list: SchemaList): JsObject = {
      val marker = token()
      lists = lists :+ (marker -> list)
      mark(o, key, marker)
    }

    def roots(array: JsValue, roots: Vector[RootSchema]): JsValue =
      each(array, roots)((element, root) => put(element, "sourceSchema", columns(root.columns)))

    def steps(array: JsValue, steps: Vector[AnalyzedStep]): JsValue =
      each(array, steps)((element, step) => put(put(element, "inputSchema", columns(step.inputSchema)), "outputSchema", columns(step.outputSchema)))

    private def each[A](array: JsValue, values: Vector[A])(f: (JsValue, A) => JsValue): JsValue = array match {
      case JsArray(elements) if elements.size == values.size => JsArray(elements.zip(values).map { case (e, v) => f(e, v) })
      case _                                                 => throw new IllegalStateException("the response shell does not list what the analysis holds")
    }
  }
}
