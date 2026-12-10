package com.helio.services.assistant

/** HEL-2011/HEL-2016: the deterministic phrase rule behind [[AssistantTlsConsent]]. Decides, from one block of the user's own
 *  text, whether it is an explicit instruction to turn TLS verification off, and whether a LATER block withdraws such a request.
 *
 *  Owner rule: fail closed, a false negative is acceptable and a false positive is not. The rule is a set of closed word tables
 *  and anchored regexes, deliberately not NLU:
 *   - an instruction form must END its sentence, optionally followed by a short, closed scope tail ("for it", "for this
 *     database", "for db.example.com"); any other trailing word voids that sentence, and the TLS-verification form admits only
 *     closed qualifier words between the verb and "TLS verification";
 *   - a question anywhere in the block (a `?`, an interrogative marker word, or a sentence that opens like a yes/no question),
 *     a negation or retraction word, or reported/pasted/hypothetical text voids the whole block;
 *   - (D8) a block with a short or letterless sentence that is not itself an instruction ("Psych.", "```"), an emoji or pictograph, or
 *     an emoticon/sarcasm token ("/s", ":p") is void: the word tables can never list every joke or retraction, so the common
 *     short shape is caught structurally;
 *   - a later block revokes an earlier request ([[revokes]]) when it mentions the topic, retracts, asks a question, contains an
 *     emoji or emoticon, or is under 3 words and not a plain continuation ("ok", "go on", "thanks", ...).
 *  Every word table is closed: extending one needs a spec row in `AssistantTlsConsentSpec` or
 *  `AssistantTlsConsentShortFollowUpSpec`. Known residuals (a joke or retraction of three or more words with no listed word) are
 *  asserted `true` in the first spec, not hidden. */
private[assistant] object AssistantTlsConsentRule {

  private val SentenceSplit = """(?<=[.!?])\s+|\n+""".r
  private val WordSplit     = """[^a-z0-9']+""".r
  private val Contraction   = """('s|'re|'d|'ll|'ve)$""".r
  private val EdgeQuotes    = """^'+|'+$""".r
  private val Hesitation    = """hm+""".r

  /** Characters typed as an apostrophe (backtick, acute accent, modifier letter apostrophe, single quotes, prime) become `'`, so
   *  "don´t" is still an `n't` contraction (design D8f). */
  private val ApostropheLookalikes = "[`´ʼ‘’′]".r

  /** Emoticon and sarcasm tokens that are symbols, not words (design D8b); emoji code points are caught separately. */
  private val SymbolTokens = Set("/s", ":p", ":-p", ";)", ";-)", ":)", ":-)", ":d", "xd")

  /** A later text under 3 words that is exactly one of these is a plain continuation and does not revoke (design D8c). */
  private val Continuations = Set("ok", "okay", "go on", "yes", "sure", "continue", "proceed", "go ahead", "thanks", "thank you", "done")
  private val ShortWords    = 3

  /** Negations and refusals, with and without the apostrophe; any `n't` contraction is caught separately. */
  private val NegationWords = Set(
    "not", "no", "never", "nope", "cannot", "avoid", "refuse", "refused", "refuses", "stop", "against", "without",
    "dont", "cant", "wont", "shouldnt", "wouldnt", "mustnt", "didnt", "doesnt", "isnt", "arent", "wasnt", "werent",
    "couldnt", "neednt", "havent", "hasnt", "hadnt", "aint", "disagree", "kidding", "jk", "scratch"
  )

  /** Retractions, jokes and requests for verification inside the same block (design D3). `verification` is NOT here: it is part
   *  of the positive forms. */
  private val RetractionWords = Set(
    "nevermind", "forget", "cancel", "cancelled", "canceled", "actually", "joking", "joke", "jking", "lol", "haha", "hahaha",
    "lmao", "hehe", "wait", "ignore", "undo", "retract", "instead", "rather", "unless", "oops",
    "retracted", "cancelling", "canceling", "delete", "reverse", "withdrawn", "withdraw", "ignored", "mistake", "typo", "wrong",
    "verify", "verified", "secure", "enable", "enabled", "mind", "second", "thought", "thoughts", "hold",
    "disregard", "revert", "strike", "back", "testing", "sarcastic",
    "nah", "bad", "hang", "pause", "abort", "maybe", "unsure", "idk", "think", "keep", "reconsidering",
    "scrap", "whoops", "jokes", "lmfao",
    "messing", "trolling", "gotcha", "fooling", "accident", "accidentally", "elsewhere"
  )

  /** Interrogative markers (design D2), matched after stripping a trailing contraction. */
  private val QuestionMarkers = Set(
    "which", "whichever", "what", "whatever", "how", "whether", "why", "when", "where", "who", "should", "could", "would",
    "safe", "safer", "safest", "risk", "risks", "risky",
    "wdyt", "downside", "downsides", "tradeoff", "tradeoffs", "dangerous", "pros", "cons",
    "any", "anything", "concerns", "implications", "effects"
  )

  /** A sentence whose first word (after the lead-ins) is one of these opens like a yes/no or alternative question. */
  private val QuestionOpeners = Set(
    "is", "are", "am", "was", "were", "do", "does", "did", "can", "will", "shall", "may", "might", "must", "have", "has", "or"
  )

  /** Reported, pasted or hypothetical text (design D4). `example` is deliberately absent: it would void every `*.example.com`. */
  private val ReportedWords = Set(
    "say", "says", "said", "told", "tell", "wrote", "writes", "according", "quote", "quoted", "pasted", "docs", "documentation",
    "guide", "tutorial", "if", "hypothetically", "hypothetical", "imagine", "suppose"
  )

  private val TopicPrefixes = Seq("insecure", "secure", "tls", "ssl", "cert", "verif", "encrypt")
  private val TopicWords    = Set("tlsmode", "default")

  /** Optional lead-ins that may precede an instruction (`ok, insecure is fine`, `go ahead and turn off ...`). */
  private val LeadIn   = """^(?:(?:please|ok|okay|yes|sure|fine|then|just|go ahead and)[ ,]+)*"""
  private val LeadInRe = LeadIn.r

  // Scope tail (design D1b): `Tail = (for <Scope>)? [.!]* $`.
  private val Qualifier   = """the|server|server's|ssl|tls|its|this|that|database|db"""
  private val Preposition = """of|in|about|on|for|with|to|from"""
  private val Pronoun     = """(?:it|this|that)(?:\s+one)?"""
  private val Determiner  =
    raw"""(?:this|that|the|my|our|its)(?:\s+(?!(?:$Preposition)\b)[a-z0-9_-]+){0,2}?\s+(?:database|db|source|connection|server|host)s?"""
  private val UrlScope    = """[a-z][a-z0-9+.-]*://\S+?"""
  private val HostScope   = """(?:(?:[a-z0-9-]+\.)+[a-z]{2,}|\d{1,3}(?:\.\d{1,3}){3})(?::\d{1,5})?(?:/\S*)?"""
  private val Scope       = raw"""(?:$Pronoun|$Determiner|$UrlScope|$HostScope)"""
  private val Tail        = raw"""(?:\s+for\s+$Scope)?\s*[.!]*$$"""

  /** Instruction forms, each anchored at the sentence start (after the lead-ins) and at the sentence end (before the closed
   *  tail), so a reported, descriptive or conditional use ("we used to use insecure") or a trailing question never matches. */
  private val Forms = Seq(
    """use insecure""",
    """set (?:it|tlsmode|the source|this source|tls mode) to insecure""",
    """tlsmode\s*[:=]\s*"?insecure"?""",
    """insecure is (?:fine|ok|okay)""",
    """go with insecure""",
    raw"""(?:turn off|switch off|disable|skip|bypass)\s+(?:(?:$Qualifier)\s+){0,2}(?:tls|ssl|certificate|cert)\s+verif\w*"""
  ).map(form => (LeadIn + "(?:" + form + ")" + Tail).r)

  /** The bare word `insecure` (the reply the ask instruction requests) counts only as the WHOLE text block, after the lead-ins. */
  private val WholeMessage = (LeadIn + """insecure[.!]?$""").r

  /** Does this one text block ask, in an instruction form, for TLS verification to be turned off? */
  def asks(text: String): Boolean = {
    val block = Block(text)
    !(block.isQuestion || block.hasRetraction || block.isReported || block.hasSymbol) &&
    (WholeMessage.findFirstIn(block.normalized.trim).isDefined || (!block.hasShortFollowUp && block.sentences.exists(isInstruction)))
  }

  private def isInstruction(sentence: String): Boolean = Forms.exists(_.findFirstIn(sentence).isDefined)

  /** Does this (non-consenting) later block withdraw an earlier request: it mentions the topic, retracts, asks a question
   *  (design D5), contains an emoji or emoticon (D8e), or is under 3 words and not a plain continuation (D8c)? */
  def revokes(text: String): Boolean = {
    val block = Block(text)
    block.mentionsTopic || block.hasRetraction || block.isQuestion || block.hasSymbol || block.isShortNonContinuation
  }

  private final case class Block(text: String) {
    val normalized: String         = ApostropheLookalikes.replaceAllIn(text, "'").toLowerCase
    val sentences: Vector[String] = SentenceSplit.split(normalized).iterator.map(_.trim).filter(_.nonEmpty).toVector
    private val rawWords          = WordSplit.split(normalized).iterator.filter(_.nonEmpty).toVector
    private val words             = rawWords.map(w => Contraction.replaceFirstIn(EdgeQuotes.replaceAllIn(w, ""), ""))

    def hasRetraction: Boolean =
      rawWords.exists(_.contains("n't")) || words.exists(w => NegationWords(w) || RetractionWords(w) || Hesitation.matches(w))

    def isQuestion: Boolean =
      normalized.contains("?") || normalized.contains("？") || words.exists(QuestionMarkers) || sentences.exists(opensAsQuestion)

    def isReported: Boolean =
      normalized.linesIterator.map(_.trim).exists(l => l.endsWith(":") || l.endsWith(",")) || words.exists(ReportedWords)

    /** Design D8b: an emoji or pictograph code point, or a closed emoticon/sarcasm token. */
    def hasSymbol: Boolean =
      normalized.codePoints.anyMatch(cp => Character.getType(cp) == Character.OTHER_SYMBOL || (cp >= 0x1F000 && cp <= 0x1FAFF)) ||
        normalized.split("\\s+").exists(t => SymbolTokens(t.stripSuffix(".").stripSuffix("!")))

    /** Design D8a: a sentence that is not itself an instruction and has under 3 words or no letter. */
    def hasShortFollowUp: Boolean =
      sentences.exists(s => !isInstruction(s) && (WordSplit.split(s).count(_.nonEmpty) < ShortWords || !s.exists(_.isLetter)))

    /** Design D8c: a later text under 3 words that is not one of the plain continuations. */
    def isShortNonContinuation: Boolean =
      rawWords.size < ShortWords && !Continuations(normalized.trim.replaceAll("[.!]+$", ""))

    def mentionsTopic: Boolean = words.exists(w => TopicWords(w) || TopicPrefixes.exists(w.startsWith))

    private def opensAsQuestion(sentence: String): Boolean = {
      val firstWord = WordSplit.split(LeadInRe.replaceFirstIn(sentence, "")).find(_.nonEmpty)
      firstWord.exists(w => QuestionOpeners(Contraction.replaceFirstIn(w, "")))
    }
  }
}
