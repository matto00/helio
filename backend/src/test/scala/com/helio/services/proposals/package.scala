package com.helio.services

import com.helio.api.protocols.proposals.{CombinedProposal, CombinedProposalApplyResponse}
import com.helio.domain.model.AuthenticatedUser
import com.helio.testsupport.TestSchemaUnits

import scala.concurrent.Future

/** HEL-2215 (specs only): [[com.helio.services.proposals.CombinedProposalService]]'s REQUIRED-parameter entry points without their
 *  `SchemaUnit`; see `com.helio.services.sources`'s package object. */
package object proposals {

  implicit class CombinedProposalServiceNoUnit(private val s: proposals.CombinedProposalService) extends AnyVal {
    def validate(combined: CombinedProposal, user: AuthenticatedUser): Future[Either[ServiceError, Unit]] =
      s.validate(combined, user, TestSchemaUnits.unit())
    def apply(combined: CombinedProposal, user: AuthenticatedUser): Future[Either[ServiceError, CombinedProposalApplyResponse]] =
      s.apply(combined, user, TestSchemaUnits.unit())
    def prewrite(combined: CombinedProposal, user: AuthenticatedUser): Future[Either[ServiceError, Unit]] =
      s.prewrite(combined, user, TestSchemaUnits.unit())
    def write(combined: CombinedProposal, user: AuthenticatedUser): Future[Either[ServiceError, CombinedProposalApplyResponse]] =
      s.write(combined, user, TestSchemaUnits.unit())
  }
}
