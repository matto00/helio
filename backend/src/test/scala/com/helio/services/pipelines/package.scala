package com.helio.services

import com.helio.api.protocols.pipelines.{CreatePipelineRequest, CreatePipelineRootRequest, NodeCapabilitiesResponse, PipelineAnalyzeProposalResponse, PipelineAnalyzeResponse, PipelineProposal, PipelineProposalApplyResponse, PipelineRootSummaryResponse, PipelineSummaryResponse}
import com.helio.domain.model.{AuthenticatedUser, PipelineId, PipelineStepId}
import com.helio.testsupport.{AnalysisResponses, TestSchemaUnits}

import scala.concurrent.{ExecutionContext, Future}

/** HEL-2215 (specs only): the REQUIRED-parameter entry points of the pipeline services without their `SchemaUnit`; see
 *  `com.helio.services.sources`'s package object for why this exists and why production code is unaffected. */
package object pipelines {

  implicit class PipelineServiceNoUnit(private val s: pipelines.PipelineService) extends AnyVal {
    def create(req: CreatePipelineRequest, user: AuthenticatedUser): Future[Either[ServiceError, PipelineSummaryResponse]] =
      s.create(req, user, TestSchemaUnits.unit())
    def addRoot(pipelineId: PipelineId, req: CreatePipelineRootRequest, user: AuthenticatedUser): Future[Either[ServiceError, PipelineRootSummaryResponse]] =
      s.addRoot(pipelineId, req, user, TestSchemaUnits.unit())
    def analyzeProposal(proposal: PipelineProposal, user: AuthenticatedUser): Future[Either[ServiceError, PipelineAnalyzeProposalResponse]] =
      s.analyzeProposal(proposal, user, TestSchemaUnits.unit()).map(_.map(AnalysisResponses.proposal))(ExecutionContext.parasitic)
    def analyze(pipelineId: PipelineId, user: AuthenticatedUser): Future[Either[ServiceError, PipelineAnalyzeResponse]] =
      s.analyze(pipelineId, user, TestSchemaUnits.unit()).map(_.map(AnalysisResponses.full))(ExecutionContext.parasitic)
    def capabilitiesAtNode(pipelineId: PipelineId, stepId: Option[PipelineStepId], user: AuthenticatedUser): Future[Either[ServiceError, NodeCapabilitiesResponse]] =
      s.capabilitiesAtNode(pipelineId, stepId, user, TestSchemaUnits.unit())
        .map(_.map(node => pipelines.PipelineNodeReads.buildNodeCapabilities(node.stepId, node.columns)))(ExecutionContext.parasitic)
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
