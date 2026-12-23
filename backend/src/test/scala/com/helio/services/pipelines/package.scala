package com.helio.services

import com.helio.api.protocols.pipelines.{CreatePipelineRequest, CreatePipelineRootRequest, PipelineAnalyzeProposalResponse, PipelineProposal, PipelineProposalApplyResponse, PipelineRootSummaryResponse, PipelineSummaryResponse}
import com.helio.domain.model.{AuthenticatedUser, PipelineId}
import com.helio.testsupport.TestSchemaUnits

import scala.concurrent.Future

/** HEL-2215 (specs only): the REQUIRED-parameter entry points of the pipeline services without their `SchemaUnit`; see
 *  `com.helio.services.sources`'s package object for why this exists and why production code is unaffected. */
package object pipelines {

  implicit class PipelineServiceNoUnit(private val s: pipelines.PipelineService) extends AnyVal {
    def create(req: CreatePipelineRequest, user: AuthenticatedUser): Future[Either[ServiceError, PipelineSummaryResponse]] =
      s.create(req, user, TestSchemaUnits.unit())
    def addRoot(pipelineId: PipelineId, req: CreatePipelineRootRequest, user: AuthenticatedUser): Future[Either[ServiceError, PipelineRootSummaryResponse]] =
      s.addRoot(pipelineId, req, user, TestSchemaUnits.unit())
    def analyzeProposal(proposal: PipelineProposal, user: AuthenticatedUser): Future[Either[ServiceError, PipelineAnalyzeProposalResponse]] =
      s.analyzeProposal(proposal, user, TestSchemaUnits.unit())
  }

  implicit class PipelineProposalServiceNoUnit(private val s: pipelines.PipelineProposalService) extends AnyVal {
    def validate(proposal: PipelineProposal, user: AuthenticatedUser): Future[Either[ServiceError, Unit]] =
      s.validate(proposal, user, TestSchemaUnits.unit())
    def apply(proposal: PipelineProposal, user: AuthenticatedUser): Future[Either[ServiceError, PipelineProposalApplyResponse]] =
      s.apply(proposal, user, TestSchemaUnits.unit())
    def prewrite(proposal: PipelineProposal, user: AuthenticatedUser): Future[Either[ServiceError, Unit]] =
      s.prewrite(proposal, user, TestSchemaUnits.unit())
    def write(proposal: PipelineProposal, user: AuthenticatedUser): Future[Either[ServiceError, PipelineProposalApplyResponse]] =
      s.write(proposal, user, TestSchemaUnits.unit())
  }
}
