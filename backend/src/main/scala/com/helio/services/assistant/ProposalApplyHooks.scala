package com.helio.services.assistant

import scala.concurrent.Future

/** HEL-2043: test seams on `AssistantProposalOutcomeService.apply`. A spec holds them on a latch so two applies genuinely overlap;
 *  production never overrides them ([[ProposalApplyHooks.None]]).
 *
 *   - `beforeClaim`: after the early read of the recorded outcome, before the claim. Two applies held here have both seen "no outcome".
 *   - `beforeWrite`: after the claim is won, before the kind's first write. */
trait ProposalApplyHooks {
  def beforeClaim(kind: String): Future[Unit] = Future.unit
  def beforeWrite(kind: String): Future[Unit]
}

object ProposalApplyHooks {
  val None: ProposalApplyHooks = new ProposalApplyHooks {
    override def beforeWrite(kind: String): Future[Unit] = Future.unit
  }
}
