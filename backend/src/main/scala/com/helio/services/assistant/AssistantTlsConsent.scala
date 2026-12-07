package com.helio.services.assistant

import com.helio.api.protocols.sources.TestConnectionResponse
import com.helio.domain.connectors.SqlTls
import com.helio.infrastructure.ai.ClaudeToolMessage
import spray.json._

/** HEL-2011: when the assistant may send a SQL `tlsMode` other than `verify`. Owner rule (2026-12-07): never, unless the user
 *  explicitly asked for it in their own words in this conversation, enforced here rather than in the prompt alone.
 *
 *  Consent ([[askedForInsecure]]) is decided deterministically from [[UserOwnText]] only (design D2): an INSTRUCTION form, never a host
 *  mention, a bare "yes", a question, a sentence with a negation anywhere in it, or the word `insecure` used descriptively.
 *  False negatives are acceptable (fail closed); the assistant asks the user to reply with the word `insecure`, which is the
 *  one form that never depends on the looser phrases. One request covers the rest of the conversation. */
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

  /** HEL-2007: the same consent decision over already-selected user texts (the refinement conversation's own turns). */
  def askedForInsecureIn(texts: Seq[String]): Boolean = texts.exists(asks)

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

  private val SentenceSplit = """(?<=[.!?])\s+|\n+""".r
  private val WordSplit     = """[^a-z0-9']+""".r
  /** Negations and refusals, with and without the apostrophe; any `n't` contraction is caught separately. Fail closed: a text
   *  block with one of these in any sentence never counts. */
  private val NegationWords = Set(
    "not", "no", "never", "nope", "cannot", "avoid", "refuse", "refused", "refuses", "stop", "against", "without",
    "dont", "cant", "wont", "shouldnt", "wouldnt", "mustnt", "didnt", "doesnt", "isnt", "arent", "wasnt", "werent",
    "couldnt", "neednt", "havent", "hasnt", "hadnt", "aint", "disagree", "kidding", "jk", "scratch"
  )

  /** Optional lead-ins that may precede an instruction (`ok, insecure is fine`, `go ahead and turn off ...`). */
  private val LeadIn = """^(?:(?:please|ok|okay|yes|sure|fine|then|just|go ahead and)[ ,]+)*"""

  /** Instruction forms, each anchored to the start of the sentence after the lead-ins, so a reported, descriptive or conditional use
   *  ("we used to use insecure", "the docs say set tlsMode to insecure", "if you skip TLS verification") never matches. The verb
   *  window is at most 2 intervening words. */
  private val Forms = Seq(
    """use insecure\b""",
    """set (?:it|tlsmode|the source|this source|tls mode) to insecure\b""",
    """tlsmode\s*[:=]\s*"?insecure\b""",
    """insecure is (?:fine|ok|okay)\b""",
    """go with insecure\b""",
    """(?:turn off|switch off|disable|skip|bypass)\s+(?:\S+\s+){0,2}?(?:tls|ssl|certificate|cert)\s+verif\w*"""
  ).map(f => (LeadIn + f).r)

  /** The bare word `insecure` (the reply the ask instruction requests) counts only as the WHOLE text block, after the lead-ins,
   *  never as one sentence among others ("Honestly? Insecure." describes, it does not instruct). */
  private val WholeMessage = (LeadIn + """insecure[.!]?$""").r

  /** A text block consents only when no sentence in it carries a negation or refusal (so a retraction in a later sentence,
   *  "Use insecure... NOT", voids the earlier one), and either the whole block is the bare word or one sentence is a question-free
   *  instruction form. */
  private def asks(text: String): Boolean = {
    val normalized = text.replace('’', '\'').toLowerCase
    val sentences  = SentenceSplit.split(normalized).iterator.map(_.trim).filter(_.nonEmpty).toVector
    !sentences.exists(negated) &&
    (WholeMessage.findFirstIn(normalized.trim).isDefined || sentences.exists(s => !s.contains("?") && Forms.exists(_.findFirstIn(s).isDefined)))
  }

  private def negated(sentence: String): Boolean =
    WordSplit.split(sentence).exists(w => NegationWords.contains(w) || w.contains("n't"))
}
