package com.helio.services.patchsets

import com.helio.api.protocols.patchsets.PatchSet
import com.helio.domain.model.AuthenticatedUser
import com.helio.services.assistant.{ApprovedHosts, AssistantConnectionGate, AssistantTlsConsent, HostKey, InlineFetchRoots, SavedHostLookup, SavedHosts, UserTypedHosts}
import org.slf4j.LoggerFactory

import scala.concurrent.{ExecutionContext, Future}
import scala.util.Try

/** HEL-2089: a gate refusal carries two texts. `modelText` is the repair prompt (names the refused host:port and root path so the
 *  model can fix it); `userText` is the second-person, value-free text the final `422` shows the user. */
private[patchsets] final case class GateRefusal(modelText: String, userText: String)

/** HEL-2007: the host and TLS rule HEL-1862/HEL-2011 gave the in-app assistant, in front of refinement's preview. A refinement
 *  patch set's `pipeline` create may carry an inline `rest_api`/`sql` root, and `PatchSetPreviewService.preview` dry-runs it: a
 *  live request to whatever host the model chose (and, for SQL, under whatever `tlsMode` it chose). So BEFORE the preview every
 *  such root must (1) for SQL, not turn TLS verification off unless the user asked, and (2) reach only a host the user saved or
 *  typed. The decisions are the assistant's own ([[AssistantTlsConsent]], [[AssistantConnectionGate]], [[UserTypedHosts]]); the
 *  roots that fetch come from [[InlineFetchRoots]].
 *
 *  Refinement has no `test_connection` step: the preview's dry run is the first contact, and this gate puts the same rule directly
 *  in front of it, so no extra verify step is needed (design D2).
 *
 *  A refusal's model text goes to the existing repair round; if the repaired set is refused too, its user text is the `422` the
 *  user sees verbatim (HEL-2089). Neither names a path, query, header, body, credential or database, and neither instructs
 *  anyone to "ask the user" or run a connection test. */
private[patchsets] object RefinementPatchSetGate {

  private val log = LoggerFactory.getLogger(getClass)

  /** The refusal of the first inline rest/sql root that fails, `None` when every root is admitted (or there is none). The saved
   *  hosts are loaded only when a root fetches, and a failed load leaves only the typed hosts (fail closed). */
  def check(patchSet: PatchSet, user: AuthenticatedUser, userTexts: Seq[String], lookup: SavedHostLookup)(implicit ec: ExecutionContext): Future[Option[GateRefusal]] = {
    val roots = InlineFetchRoots.of(patchSet).toVector
    if (roots.isEmpty) Future.successful(None)
    else
      savedHosts(lookup, user).map { saved =>
        val approved = ApprovedHosts(UserTypedHosts.fromTexts(userTexts), saved)
        val consent  = AssistantTlsConsent.askedForInsecureIn(userTexts)
        roots.iterator.flatMap(r => refusal(r, approved, consent)).nextOption()
      }
  }

  private def savedHosts(lookup: SavedHostLookup, user: AuthenticatedUser)(implicit ec: ExecutionContext): Future[SavedHosts] =
    Try(lookup.load(user)).fold(Future.failed, identity).recover { case e =>
      // Class name only: a stored source row carries a SQL password and must never reach a log line.
      log.warn("refinement saved-host lookup failed ({}); only typed hosts are approved", e.getClass.getSimpleName)
      SavedHosts.Empty
    }

  /** TLS consent first (SQL), then the host. */
  private def refusal(located: InlineFetchRoots.Located, approved: ApprovedHosts, consent: Boolean): Option[GateRefusal] =
    located.root match {
      case InlineFetchRoots.Rest(c) =>
        AssistantConnectionGate.restDecision(c, approved).left.toOption.map(t => GateRefusal(hostMessage(located, t), RestHostUserText))
      case InlineFetchRoots.Sql(c) =>
        if (AssistantTlsConsent.check(c.tlsMode, consent).isLeft) Some(GateRefusal(tlsMessage(located), SqlTlsUserText))
        else AssistantConnectionGate.sqlDecision(c, approved).left.toOption.map(t => GateRefusal(hostMessage(located, t), SqlHostUserText))
    }

  // HEL-2089: the `422` text the drawer shows verbatim. Second person, and no host, port, path or value (the model text keeps host:port).
  // Pinned by shared-test-fixtures/refinement-refusal/user-texts.json.
  private[patchsets] val RestHostUserText: String =
    "This change adds a source at a web address that isn't one of your saved sources or connectors, and you haven't typed it in this " +
      "conversation, so it wasn't contacted. To use it, include its full URL in your message, or ask to use one of your saved sources instead."

  private[patchsets] val SqlHostUserText: String =
    "This change adds a database source at an address that isn't one of your saved sources or connectors, and you haven't typed it in this " +
      "conversation, so it wasn't contacted. To use it, include its connection URL in your message, or ask to use one of your saved sources instead."

  private[patchsets] val SqlTlsUserText: String =
    "This change adds a database source with TLS verification turned off, which you haven't asked for, so nothing was contacted. " +
      "To turn verification off, say so in your message, for example with the word insecure."

  private def hostMessage(located: InlineFetchRoots.Located, target: Option[HostKey]): String =
    s"${located.location} ${target.map(_.display).getOrElse("an unrecognised host")} is not a host of the user's saved sources or connectors, " +
      "and the user has not typed it in this conversation, so it was not contacted. An inline source root must use a saved source " +
      "by sourceId, or be removed. To use this host, its URL must be included in the message that asks for it."

  private def tlsMessage(located: InlineFetchRoots.Located): String =
    s"${located.location} tlsMode other than \"verify\" is refused because the user has not asked to turn off TLS verification, " +
      "so nothing was contacted. Remove tlsMode (verification stays on). To turn it off, the message that asks for this source " +
      "must say so in its own words, for example with the word insecure."
}
