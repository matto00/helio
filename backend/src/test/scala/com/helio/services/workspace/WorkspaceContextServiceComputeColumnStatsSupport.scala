package com.helio.services.workspace

import com.helio.services.workspace.WorkspaceContextService
import com.helio.infrastructure.persistence.pipelines.OutputRepository
import org.mockito.Mockito.mock
import com.helio.api.JsonProtocols
import com.helio.domain.model.DataField
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._
import scala.concurrent.ExecutionContext

/** Shared fixtures and setup of [[WorkspaceContextServiceComputeColumnStatsSpec]] (HEL-1975: moved out of the spec's class body,
 *  verbatim apart from `private` -> `protected`). */
trait WorkspaceContextServiceComputeColumnStatsSupport { this: AnyWordSpec with Matchers with JsonProtocols =>

  protected implicit val ec: ExecutionContext = ExecutionContext.global

  protected val service = new WorkspaceContextService(null, null, mock(classOf[OutputRepository]), null)

  protected def structuredField(name: String, dataType: String = "string"): DataField =
    DataField(name = name, displayName = name, dataType = dataType, nullable = false)

}
