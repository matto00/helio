package com.helio.api.protocols.assistant

import com.helio.api.protocols.assistant.AssistantProposalSchemaSupport.enumSchema
import com.helio.domain.engine.SourceReadLimits
import com.helio.domain.model.{OutputKind, PipelineStepKind}
import com.helio.domain.panels.OutputBindingSpec
import com.helio.services.pipelines.OutputConfigValidation
import spray.json._

/** HEL-1983: the `propose_pipeline` schema fragments (source, step, Output, example), moved verbatim out of
 *  `AssistantProposalToolSchemas`. Shared outward: `PipelineProposalSchema` (`propose_combined`),
 *  `PipelineProposalSourceSchema`, `OutputShapeDoc` and the two Insight reads docs (`propose_patch_set`). */
private[assistant] object AssistantProposalPipelineSchemas {

  /** HEL-2011: the sql config's `tlsMode` key as the model reads it (test_connection and the inline roots share it). The
   *  rule is also enforced in code (`AssistantTlsConsent`), so this text only keeps the model from trying. */
  val SqlTlsModeDoc: String =
    "tlsMode?: \"verify\" (default) | \"insecure\" - never send insecure unless the user asked for it in their own message"

  /** HEL-1639 D3/D7: how an Output's chart/table shape is written, generated from the binding specs so it cannot drift:
   *  `config.fieldMapping` maps each slot to a column name that exists AT the Output's node. */
  private[assistant] val OutputShapeDoc: String = {
    val slots = OutputBindingSpec.All.map { spec =>
      val required = spec.requiredSlots
      val optional = spec.optionalSlots.map(_ + "?")
      val all      = required ++ optional
      s"${OutputKind.asString(spec.outputKind)}: ${if (all.isEmpty) "no slots" else all.mkString(", ")}"
    }
    "An Output's shape lives in its config: config.fieldMapping maps each slot to a column name that exists at the " +
      s"Output's node (slots -- ${slots.mkString("; ")}), and a chart also sets config.chartType. A panel never carries fieldMapping."
  }

  // ── PipelineProposal (schemas/pipelines/pipeline-proposal.schema.json) ───────────────────────────────────

  private[assistant] val PipelineProposalSourceSchema: JsObject = JsObject(
    "type" -> JsString("object"),
    "description" -> JsString(
      "One pipeline root. EITHER an existing data source: {sourceId} alone (no `type`), OR a new inline source: " +
        "{type, name, config}. Never both. sourceId must be a DATA SOURCE id from find; an Output id is NOT a source " +
        "(to build on an Output's data, add steps/Outputs to its pipeline with propose_patch_set)."
    ),
    "additionalProperties" -> JsFalse,
    "properties" -> JsObject(
      "sourceId" -> JsObject(
        "type" -> JsString("string"),
        "description" -> JsString("Existing-source branch — id of a caller-owned DataSource to reuse as-is.")
      ),
      "type" -> JsObject(
        "type" -> JsString("string"),
        "enum" -> JsArray(Vector("csv", "rest_api", "sql", "static", "dataset").map(JsString(_))),
        "description" -> JsString(
          "Inline-source branch — mutually exclusive with sourceId. csv is not supported by " +
            "propose_pipeline/validate: it requires an uploaded file byte stream this tool has no channel for."
        )
      ),
      "name" -> JsObject("type" -> JsString("string"), "description" -> JsString("Inline-source branch — the new source's display name.")),
      "config" -> JsObject(
        "type" -> JsString("object"),
        "description" -> JsString(
          "Inline-source branch — the per-kind config payload selected by type: rest_api " +
            s"{connectorId, endpoint?, method?, queryParams?, headers?, pagination?, rateLimit?, rowCap?, maxResponseBytes?} (rowCap 1..${SourceReadLimits.RowCapCeiling} raises the default run row cap, maxResponseBytes up to ${SourceReadLimits.MaxResponseBytesCeiling} bytes raises the default body limit; pagination is the " +
            "REST source's paging config, e.g. {\"style\":\"page\",\"pageSize\":100}; omit it for an unpaged API; rateLimit is {maxRetries?, maxWaitSeconds?, retryOn503?, minIntervalMs?}, a 429 retry and optional request throttle, omit it for the defaults; " +
            "connectorId must reference an " +
            "already-created Connector; auth lives on the Connector, never here — a bare 'url' legacy " +
            "shape is dual-supported but resolved ephemerally, never persisting a Connector). " +
            "If list_connectors/find found no suitable existing Connector, use newConnector instead of " +
            "connectorId/url: {name, baseUrl, authType, apiKeyName?, apiKeyPlacement?, " +
            "retrievalInstructions} — exactly one of connectorId/url/newConnector must be set. " +
            "retrievalInstructions must describe WHERE a human obtains the key for this API (e.g. " +
            "'Generate an API key at https://dashboard.stripe.com/apikeys') and must NEVER contain an " +
            "actual key value — you are never given a key to leak, and the review UI renders this " +
            "string as display-only instructions, never as a value that can flow anywhere near the " +
            "credential itself; " +
            s"sql {dialect, host, port, database, user, password, query, rowCap?, $SqlTlsModeDoc}; " +
            "static {columns, rows}."
        )
      ),
      "clientId" -> JsObject(
        "type" -> JsString("string"),
        "description" -> JsString(
          "HEL-914: request-scoped id a parentless step's rootClientId binds to when roots has " +
            "more than one element. Not persisted."
        )
      )
    )
  )

  // HEL-1639 D3: strict step shape. `type` is the registry's authorable step types (never a hand list); the `oneOf`
  // narrows `config` to the chosen op's schema (see AssistantStepSchemas, pinned to the registry by its spec).
  private val PipelineProposalStepSchema: JsObject = JsObject(
    "type" -> JsString("object"),
    "description" -> JsString(
      "One pipeline step. type MUST be one of the listed step types (there is no passthrough); config MUST match " +
        "that type's shape. Reference columns that exist at the step's input (the previous step's outputSchema)."
    ),
    "additionalProperties" -> JsFalse,
    "properties" -> JsObject(
      "clientId" -> JsObject(
        "type" -> JsString("string"),
        "description" -> JsString(
          "Request-scoped only, never persisted -- lets a LATER step's parentStepId, or an " +
            "output's nodeStepClientId, target this step within the SAME proposal."
        )
      ),
      "type"         -> enumSchema(PipelineStepKind.Authorable.toSeq.sorted: _*),
      "config"       -> JsObject("type" -> JsString("object")),
      "parentStepId" -> JsObject(
        "type" -> JsString("string"),
        "description" -> JsString(
          "Optional -- an EARLIER step's clientId in this same proposal to branch off. Absent " +
            "extends the trunk (parented off the previous trunk step, or the source if this is the " +
            "first step)."
        )
      ),
      "enabled" -> JsObject(
        "type" -> JsArray(Vector(JsString("boolean"), JsString("null"))),
        "description" -> JsString(
          "Optional -- whether this step is active in the pipeline. Absent/null defaults to enabled."
        )
      ),
      "rootClientId" -> JsObject(
        "type" -> JsArray(Vector(JsString("string"), JsString("null"))),
        "description" -> JsString(
          "HEL-913: names WHICH root (by its OWN clientId) a PARENTLESS step attaches to -- " +
            "required (and validated) only when the proposal names more than one root; " +
            "meaningless alongside a non-absent parentStepId."
        )
      )
    ),
    "required" -> JsArray(Vector(JsString("clientId"), JsString("type"), JsString("config"))),
    "oneOf" -> AssistantStepSchemas.stepVariants
  )

  /** HEL-1779 D3: the `reads.outputs` rule of an insight on a NEW pipeline (`PipelineCreatePreflight` refuses any named id,
   *  there being no stored Output yet), and what applying the proposal does to an `on_run` insight. */
  private[assistant] val InsightNewPipelineReadsDoc: String =
    "insight on a new pipeline: a non-empty reads.outputs is rejected with 400 (the pipeline has no stored Output to read yet), so omit reads " +
      "(the insight then reads the other Outputs on its node) and add reads later with a propose_patch_set output update. " +
      "Applying this proposal runs the pipeline, and that run renders an insight whose refresh is on_run (the default) and is charged to the pipeline owner; " +
      "set refresh: \"manual\" (or daily) unless the user asked for the narrative now."

  /** HEL-1779 D3: the `reads.outputs` rule of an insight on an EXISTING pipeline (output create/update in a patch set). */
  private[assistant] val InsightExistingPipelineReadsDoc: String =
    "insight on an existing pipeline (output create or update): reads.outputs names stored ids (from get_resource on the pipeline) of OTHER non-insight Outputs of the same pipeline, " +
      "never a $ref: and never an Output the same patch set deletes. Creating an insight writes no render and starts no run: it renders on its next trigger " +
      "(the next real run for on_run, the daily pass for daily, a refresh for manual)."

  // HEL-907 task 1.1: a proposal's Output(s) -- zero, one, or many, each optionally targeting a
  // specific step (by clientId) rather than always the pipeline's final trunk step.
  private val PipelineProposalOutputSchema: JsObject = JsObject(
    "type" -> JsString("object"),
    "additionalProperties" -> JsFalse,
    "properties" -> JsObject(
      "nodeStepClientId" -> JsObject(
        "type" -> JsString("string"),
        "description" -> JsString(
          "Optional -- a step's clientId in this same proposal's steps[] to attach this Output to. " +
            "Absent means the pipeline's raw source (before any step)."
        )
      ),
      "kind" -> JsObject(
        "type" -> JsString("string"),
        "enum" -> JsArray(OutputKind.all.map(k => JsString(OutputKind.asString(k))))
      ),
      "name"   -> JsObject("type" -> JsString("string")),
      "config" -> JsObject(
        "type"        -> JsString("object"),
        "description" -> JsString(OutputShapeDoc + " " + OutputConfigValidation.KeysDoc + " " + InsightNewPipelineReadsDoc)
      ),
      "rootClientId" -> JsObject(
        "type" -> JsArray(Vector(JsString("string"), JsString("null"))),
        "description" -> JsString(
          "HEL-913: names WHICH root a root-bound Output (nodeStepClientId absent) attaches to " +
            "-- required (and validated) only when the proposal names more than one root; " +
            "meaningless alongside a non-absent nodeStepClientId."
        )
      )
    ),
    "required" -> JsArray(Vector(JsString("kind"), JsString("name")))
  )

  // HEL-700 design.md D2/D3 — inline-source branch (`type`/`name`/`config`, no `sourceId`),
  // demonstrating source-branch exclusivity. Decode-pinned against `pipelineProposalFormat`.
  private val PipelineProposalExample: JsValue =
    """{
      "pipelineName": "Weekly Signups",
      "roots": [
        {
          "type": "rest_api",
          "name": "Signups API",
          "config": { "connectorId": "conn_example_from_find", "endpoint": "/signups", "method": "GET" }
        }
      ],
      "steps": [
        { "clientId": "s1", "type": "cast", "config": { "casts": { "signups": "integer" } } }
      ],
      "outputs": [
        { "nodeStepClientId": "s1", "kind": "table", "name": "Weekly Signups" }
      ]
    }""".parseJson

  private[assistant] val PipelineProposalSchema: JsObject = JsObject(
    "type" -> JsString("object"),
    "additionalProperties" -> JsFalse,
    "properties" -> JsObject(
      "pipelineName" -> JsObject("type" -> JsString("string")),
      "roots"        -> JsObject(
        "type" -> JsString("array"),
        "items" -> PipelineProposalSourceSchema,
        "description" -> JsString(
          "HEL-914: non-empty. One root per proposed pipeline source, in request order -- a " +
            "parentless step on a multi-root proposal MUST name its root via rootClientId " +
            "(never a silent default to roots[0])."
        )
      ),
      "steps"        -> JsObject("type" -> JsString("array"), "items" -> PipelineProposalStepSchema),
      "outputs"      -> JsObject(
        "type" -> JsString("array"),
        "items" -> PipelineProposalOutputSchema,
        "description" -> JsString("Optional -- omit or leave empty to create the pipeline with zero Outputs.")
      )
    ),
    "required" -> JsArray(Vector("pipelineName", "roots", "steps").map(JsString(_))),
    "examples" -> JsArray(Vector(PipelineProposalExample))
  )
}
