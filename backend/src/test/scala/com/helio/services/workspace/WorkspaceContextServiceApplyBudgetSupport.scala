package com.helio.services.workspace

import com.helio.api.protocols.sources.ConnectorSummary
import com.helio.api.protocols.workspace.{WorkspaceContextAgentSection, WorkspaceContextColumn, WorkspaceContextColumnStats, WorkspaceContextCounts}
import com.helio.api.protocols.workspace.{WorkspaceContextOutput, WorkspaceContextJoinHint, WorkspaceContextProtocol, WorkspaceContextResponse}
import com.helio.services.workspace.WorkspaceContextBudget
import com.helio.domain.model.PagedResult
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

/** Shared fixtures and setup of [[WorkspaceContextServiceApplyBudgetSpec]] (HEL-1975: moved out of the spec's class body,
 *  verbatim apart from `private` -> `protected`). */
trait WorkspaceContextServiceApplyBudgetSupport { this: AnyWordSpec with Matchers with WorkspaceContextProtocol =>


  protected val NaturalSampleRowCount    = 5
  protected val NaturalExampleValueCount = 5

  /** Deliberately large per-row/per-example-value payloads so a single unit
   *  cut (one row, one example value) always recovers far more than the
   *  1-byte margin the "-1" budgets below rely on — makes every threshold
   *  test robust to exact JSON-overhead arithmetic (quotes/braces/commas)
   *  without hand-computing it. */
  protected def paddedValue(prefix: String, i: Int): String = prefix + ("x" * 300) + i

  protected def dataTypeFixture(id: String): WorkspaceContextOutput =
    WorkspaceContextOutput(
      id = id,
      name = s"dt-$id",
      sourceId = None,
      pipelineOutput = true,
      columns = Vector(WorkspaceContextColumn("value", "string", nullable = true, semanticRole = "text")),
      computedColumns = Vector.empty,
      version = 1,
      tag = None,
      sampleRows = (1 to NaturalSampleRowCount).map(i => JsObject("value" -> JsString(paddedValue("row-", i)))).toVector,
      columnStats = Map(
        "value" -> WorkspaceContextColumnStats(
          nullRate = 0.0,
          distinctCount = NaturalExampleValueCount,
          distinctCountCapped = false,
          exampleValues = (1 to NaturalExampleValueCount).map(i => JsString(paddedValue("ex-", i))).toVector,
          min = None,
          max = None,
          mean = None
        )
      )
    )

  protected def joinHintFixture(i: Int): WorkspaceContextJoinHint =
    WorkspaceContextJoinHint(
      leftOutputId = s"left-$i",
      leftColumn = "value",
      rightOutputId = s"right-$i",
      rightColumn = "value",
      confidence = 0.9 - (i * 0.001)
    )

  protected val NaturalJoinHintCount = 3

  protected val connectorFixture: Vector[ConnectorSummary] =
    Vector(ConnectorSummary(id = "conn-1", name = "My API", kind = "rest_api", host = "https://api.example.com", pending = false))

  protected def baseResponse(
      dataTypes: Vector[WorkspaceContextOutput],
      joinHints: Vector[WorkspaceContextJoinHint] = (1 to NaturalJoinHintCount).map(joinHintFixture).toVector,
      connectors: Vector[ConnectorSummary] = connectorFixture
  ): WorkspaceContextResponse =
    WorkspaceContextResponse(
      generatedAt = "2024-01-01T00:00:00Z",
      counts = WorkspaceContextCounts(dataSources = 0, dataTypes = dataTypes.size, pipelines = 0, dashboards = 0),
      dataSources = Vector.empty,
      dataTypes = dataTypes,
      pipelines = Vector.empty,
      dashboards = Vector.empty,
      joinHints = joinHints,
      truncation = WorkspaceContextBudget.PlaceholderTruncation,
      agentContext = WorkspaceContextAgentSection.empty,
      connectors = connectors
    )

  protected val threeDataTypes: Vector[WorkspaceContextOutput] =
    Vector("a", "b", "c").map(dataTypeFixture)

  protected val emptyPage: PagedResult[Unit] = PagedResult(Vector.empty, 0, 0, 200)

  protected def naturalSizeOf(response: WorkspaceContextResponse): Int =
    WorkspaceContextBudget.apply(response, Int.MaxValue, emptyPage, emptyPage, emptyPage).truncation.estimatedSizeBytes

  /** The response's real, independently-measured CORE (every field except
   *  `truncation`) serialized length — computed via the SAME public
   *  formatter production code uses, but NOT by calling any of
   *  `WorkspaceContextBudget`'s own private helpers, so this is an honest
   *  cross-check of `estimatedSizeBytes`'s arithmetic, not a tautology. */
  protected def realCoreSize(response: WorkspaceContextResponse): Int = {
    val full = workspaceContextResponseFormat.write(response).asJsObject
    JsObject(full.fields - "truncation").compactPrint.length
  }


}
