package com.helio.services.assistant

import com.helio.api.protocols.patchsets.PatchSet

/** HEL-1862 (skeptic-final-1.md CR1, design D10): `propose_patch_set` previews every edit, and a `pipeline` `create` edit
 *  with an INLINE `rest_api` or `sql` root makes `PatchSetPreviewService` start a live request to the model's own url or
 *  host (`PipelineRootDryRun.rootSchema`, charged preview). That is the only patch-set edit that fetches a source
 *  (audited in design D10), so it gets the same rule `propose_pipeline` has: the identical root config must already have
 *  passed the gated `test_connection` this turn. This runs BEFORE `preview`, so a refusal makes no request at all.
 *
 *  HEL-2011: an inline `sql` root whose `tlsMode` is not `verify` is first refused unless the user asked for it
 *  ([[AssistantTlsConsent]]), ahead of the unverified check. The roots that fetch come from [[InlineFetchRoots]] (HEL-2007). */
private[assistant] object AssistantPatchSetGate {

  /** The refusal message for the first inline rest/sql root of a `pipeline` create edit that is refused, if any. */
  def firstRefusedRoot(patchSet: PatchSet, verified: Set[VerifiedConfig], tlsConsent: Boolean): Option[String] =
    InlineFetchRoots.of(patchSet).flatMap(located => refusal(located, verified, tlsConsent)).nextOption()

  private def refusal(located: InlineFetchRoots.Located, verified: Set[VerifiedConfig], tlsConsent: Boolean): Option[String] = {
    val prefix = s"propose_patch_set: ${located.location}"
    located.root match {
      case InlineFetchRoots.Rest(c) => if (verified.contains(VerifiedConfig.Rest(c))) None else Some(unverifiedMessage(prefix))
      case InlineFetchRoots.Sql(c) =>
        AssistantTlsConsent.check(c.tlsMode, tlsConsent) match {
          case Left(consentRefusal)                                => Some(s"$prefix $consentRefusal")
          case Right(_) if verified.contains(VerifiedConfig.Sql(c)) => None
          case Right(_)                                             => Some(unverifiedMessage(prefix))
        }
    }
  }

  private def unverifiedMessage(prefix: String): String = s"$prefix call test_connection with this exact config before proposing it"
}
