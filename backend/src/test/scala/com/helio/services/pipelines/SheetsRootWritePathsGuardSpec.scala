package com.helio.services.pipelines

import com.helio.api.protocols.pipelines.{CreatePipelineRequest, CreatePipelineRootRequest, PipelineProposal, PipelineProposalSource, ProposalRestApiConfig}
import com.helio.api.protocols.sources.RestApiConfigPayload
import com.helio.domain.model.RestSource
import com.helio.infrastructure.persistence.pipelines.OutputRepository
import com.helio.infrastructure.storage.LocalFileSystem
import com.helio.services.ratelimit.SourceFetchBudget
import com.helio.services.sources.{DataSourceService, SheetsDerivationFixture}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile

import java.nio.file.Paths
import java.util.UUID

/** HEL-2227 2.8 GUARDS (green today, each shown failable by a recorded mutation, see evidence/mutations.md): an inline pipeline root create and a proposal
 *  apply store the request derived from a Sheets source's parameters, because both go through `SourceService.validateRestCreate`. */
class SheetsRootWritePathsGuardSpec extends AnyWordSpec with Matchers with SheetsDerivationFixture {

  private def storedByName(name: String): RestSource = {
    import PostgresProfile.api._
    val id = await(db.run(sql"SELECT id FROM data_sources WHERE name = $name".as[String])).head
    storedRest(id)
  }

  "GUARD: a Sheets source written through an inline root" should {
    "store the derived endpoint when an inline pipeline root creates it" in {
      val name = s"inline-${UUID.randomUUID()}"
      val root = CreatePipelineRootRequest(
        `type`     = Some("rest_api"),
        name       = Some(name),
        restConfig = Some(RestApiConfigPayload(connectorId = Some(sheetsConnector.id.value), endpoint = Some("/spreadsheets/stale/values/X"), parameters = Some(sheetsParams("E5:F9"))))
      )
      await(pipelineService.create(CreatePipelineRequest("p", Vector(root)), owner)).isRight shouldBe true
      storedByName(name).config.endpoint shouldBe derivedEndpoint("E5:F9")
    }

    "store the derived endpoint when a proposal apply creates it" in {
      val name     = s"proposal-${UUID.randomUUID()}"
      val config   = ProposalRestApiConfig(connectorId = Some(sheetsConnector.id.value), endpoint = Some("/spreadsheets/stale/values/X"), parameters = Some(sheetsParams("G7:H9")))
      val proposal = PipelineProposal(pipelineName = "applied", roots = Vector(PipelineProposalSource(None, Some("rest_api"), Some(name), None, Some(config), None, None)), steps = Vector.empty)
      val dsService = new DataSourceService(dataSourceRepo, new LocalFileSystem(Paths.get("/")))
      val service   = new PipelineProposalService(on, dsService, pipelineService, runService, dataSourceRepo, new OutputRepository(ctx), SourceFetchBudget.default())
      await(service.apply(proposal, owner)).isRight shouldBe true
      storedByName(name).config.endpoint shouldBe derivedEndpoint("G7:H9")
    }
  }
}
