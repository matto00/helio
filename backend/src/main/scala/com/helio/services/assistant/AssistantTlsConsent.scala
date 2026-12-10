package com.helio.services.assistant

import com.helio.api.protocols.sources.TestConnectionResponse
import com.helio.domain.connectors.SqlTls
import com.helio.infrastructure.ai.ClaudeToolMessage
import spray.json._

/** HEL-2011: when the assistant may send a SQL `tlsMode` other than `verify`. Owner rule (2026-12-07): never, unless the user
 *  explicitly asked for it in their own words in this conversation, enforced here rather than in the prompt alone.
 *
 *  Consent ([[askedForInsecure]]) is decided deterministically from [[UserOwnText]] only (design D2): an INSTRUCTION form, never a host
 *  mention, a bare "yes", a question, a block with a negation or retraction anywhere in it, or the word `insecure` used descriptively.
 *  The phrase rule lives in [[AssistantTlsConsentRule]] (HEL-2016 tightened it: sentence-final instruction forms with a closed scope
 *  tail, block-level questions and retractions, reported text, and short, symbol or emoji follow-ups). False negatives are acceptable
 *  (fail closed); the assistant asks the user to reply with the word `insecure`, which is the one form that never depends on the
 *  looser phrases. One request covers the rest of the conversation, unless a later user message mentions TLS or `insecure`,
 *  retracts, asks a question, contains an emoji or emoticon, or is under 3 words and not a plain continuation such as "ok" or
 *  "go on" (HEL-2016). */
private[services] object AssistantTlsConsent {

  /** What `insecure` means; the same fact the SQL source UI warning states. */
  private val Meaning =
    "\"insecure\" means the connection is encrypted only when the server offers TLS and the certificate is never verified, " +
      "so the password and data can be read or changed in transit."

  /** The tool-result error for a non-`verify` `tlsMode` sent without consent (design D3/D4). */
  val RefusalMessage: String =
    "The user has not asked to turn off TLS verification, so tlsMode \"insecure\" is refused and nothing was contacted. " + Meaning +
      " Do not retry: ask the user whether to turn verification off for this source."

  /** Appended to a `verify` connection test refused for TLS (design D5). */
  val AskUserInstruction: String =
    "Explain to the user that the database server did not pass TLS verification. " + Meaning +
      " Ask whether to turn verification off for this source and tell them to reply with the word insecure to confirm. " +
      "Never set tlsMode to \"insecure\" unless the user asked for it in their own message."

  val InstructionField = "assistantInstruction"

  /** Has the user, in their own messages of this conversation, asked for TLS verification to be turned off? */
  def askedForInsecure(history: Seq[ClaudeToolMessage], message: String): Boolean =
    askedForInsecureIn(UserOwnText.texts(history, message))

  /** HEL-2007: the same consent decision over already-selected user texts (the refinement conversation's own turns), in
   *  conversation order. HEL-2016: consent is the last consenting text, and holds only while no LATER text revokes it (mentions
   *  the topic, retracts, asks a question, contains an emoji or emoticon, or is a short non-continuation reply, without itself
   *  consenting). Only ever removes consent. */
  def askedForInsecureIn(texts: Seq[String]): Boolean = {
    val last = texts.lastIndexWhere(AssistantTlsConsentRule.asks)
    last >= 0 && !texts.drop(last + 1).exists(AssistantTlsConsentRule.revokes)
  }

  /** `Right` for an absent, null or exactly `"verify"` `tlsMode`, and for anything with consent; otherwise the refusal.
   *  Anything else without consent (`"INSECURE"`, `false`, a number) is a downgrade: the gate never relies on the service's
   *  own `400` for a malformed value. */
  def check(tlsMode: Option[JsValue], consent: Boolean): Either[String, Unit] = tlsMode match {
    case None | Some(JsNull) | Some(JsString("verify")) => Right(())
    case _ if consent                                    => Right(())
    case _                                               => Left(RefusalMessage)
  }

  /** The connection-test JSON, plus [[AskUserInstruction]] when the response is exactly the curated TLS refusal. */
  def withAskInstruction(response: TestConnectionResponse, json: JsValue): JsValue = json match {
    case obj: JsObject if response.error.contains(SqlTls.RefusedMessage) => JsObject(obj.fields + (InstructionField -> JsString(AskUserInstruction)))
    case other                                                          => other
  }
}
