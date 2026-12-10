package com.helio.services.assistant

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

/** HEL-2016 design D8: short, symbol or emoji follow-ups void a block, a short later text revokes unless it is a plain
 *  continuation, and the cheap word additions for evaluation-1.md CR1. The cycle-1 phrase tables live in
 *  [[AssistantTlsConsentSpec]]. */
class AssistantTlsConsentShortFollowUpSpec extends AnyWordSpec with Matchers {

  private def asked(message: String): Boolean = AssistantTlsConsent.askedForInsecure(Seq.empty, message)
  private def askedIn(texts: Seq[String]): Boolean = AssistantTlsConsent.askedForInsecureIn(texts)

  "AssistantTlsConsent (D8, evaluation-1 CR1)" should {

    // CR1a: joke and sarcasm markers that are symbols, not words
    val symbols = Seq(
      "Use insecure. 😂",
      "Use insecure.\n😂",
      "Use insecure. 🙃",
      "Use insecure. /s",
      "Use insecure.\n/s",
      "Use insecure. :P",
      "Use insecure. ;)",
      "Use insecure. xD",
      "Use insecure for it. and this is a long sentence 😂",
      "Use insecure for it. that is totally fine /s",
      "Use insecure for it. that is totally fine :p",
      "Use insecure for it. that is totally fine ;)"
    )
    // CR1b: inflections of listed retraction words and same-class retractions
    val retractions = Seq(
      "Use insecure. Retracted.",
      "Use insecure. Cancelling that.",
      "Use insecure. Delete that.",
      "Use insecure. Reverse that.",
      "Use insecure. Withdrawn.",
      "Use insecure. Ignored.",
      "Use insecure. My mistake.",
      "Use insecure. Typo.",
      "Use insecure. Wrong one.",
      "Use insecure. Ugh, wrong button.",
      // evaluation-2 CR2(a): jokes and accidental-send retractions of three or more words (D8(e) words)
      "Use insecure. Just messing with you.",
      "Use insecure. I was trolling you.",
      "Use insecure. Gotcha, you fell for it.",
      "Use insecure. Just fooling around here.",
      "Use insecure. Sent that by accident.",
      "Use insecure. Sent that accidentally.",
      "Use insecure. Meant to send that elsewhere.",
      // three or more words, so only the D8(d) word additions can close them
      "Use insecure. Retracted that one",
      "Use insecure. I am cancelling that",
      "Use insecure. Delete that one please",
      "Use insecure. That was my mistake",
      "Use insecure. Typo in my last message",
      "Use insecure. Withdrawn for now",
      "Use insecure. Sorry, wrong chat.",
      "Use insecure. Psych.",
      "Use insecure. Belay that.",
      "Use insecure. Correct me"
    )
    // CR1c: questions with no `?` and no cycle-1 marker
    val questions = Seq(
      "Use insecure. Any downside",
      "Use insecure. Downsides",
      "Use insecure. Tradeoffs",
      "Use insecure. Explain the tradeoffs",
      "Use insecure. Pros and cons",
      "Use insecure. Wdyt",
      "Use insecure. Dangerous",
      "Use insecure. Any downside to that",
      "Use insecure. Wdyt of that idea",
      "Use insecure. It is dangerous stuff",
      "Use insecure. List the pros and cons",
      // skeptic-final-1 CR2: questions of three or more words with no `?` and no cycle-3 marker (D8(f) markers)
      "Use insecure. Any concerns with that",
      "Use insecure. Anything I need to know",
      "Use insecure. Any side effects",
      "Use insecure. Any problems with that？",
      "Use insecure. Sounds good to you？",
      "Disable TLS verification. Explain the implications."
    )
    // skeptic-final-1 CR1: negations typed with an apostrophe lookalike (backtick, acute accent, modifier letter, quotes, prime)
    val apostrophes = Seq("`", "´", "ʼ", "‘", "’", "′")
    apostrophes.foreach { a =>
      s"not count (D8(f) apostrophe U+${Integer.toHexString(a.codePointAt(0)).toUpperCase}): same block" in {
        asked(s"Use insecure. I don${a}t want that.") shouldBe false
      }
      s"not count (D8(f) apostrophe U+${Integer.toHexString(a.codePointAt(0)).toUpperCase}): later turn" in {
        askedIn(Seq("use insecure", s"don${a}t do that")) shouldBe false
        askedIn(Seq("use insecure", s"I don${a}t want that anymore")) shouldBe false
      }
    }
    Seq("any concerns with that", "anything I need to know first", "any side effects of that").foreach { later =>
      s"not count after a later question without a mark: '$later'" in { askedIn(Seq("use insecure", later)) shouldBe false }
    }
    // non-blocking pasted shapes that are structurally short or letterless
    val pasted = Seq(
      "```\nuse insecure\n```",
      "```\ntlsMode: insecure\n```",
      "1. use insecure",
      "Example\nuse insecure",
      "Use insecure. Thanks."
    )
    Seq("symbol" -> symbols, "retraction" -> retractions, "question" -> questions, "pasted/short" -> pasted).foreach { case (label, rows) =>
      rows.foreach(text => s"not count (D8 $label): '$text'" in { asked(text) shouldBe false })
    }

    // D8(c): a later text under 3 words revokes unless it is a plain continuation; D8(d) words revoke later too
    Seq(
      Seq("use insecure", "Typo."),
      Seq("use insecure", "Retracted."),
      Seq("use insecure", "😂"),
      Seq("use insecure", "/s"),
      Seq("use insecure", "Delete that"),
      Seq("use insecure", "Wdyt"),
      Seq("use insecure", "Any downside"),
      Seq("use insecure", "build it"),
      // evaluation-2 CR1: an emoji in a later text of any length revokes (D8(e)); "you fell for it" has no listed word
      Seq("use insecure", "you fell for it 😂"),
      Seq("use insecure", "just messing with you 😂"),
      Seq("use insecure", "great, now build it 🚀"),
      Seq("use insecure", "that was totally fine :p"),
      Seq("use insecure", "sent that by accident"),
      Seq("use insecure", "gotcha, you fell for it")
    ).foreach(texts => s"not count after a short later text: $texts" in { askedIn(texts) shouldBe false })

    Seq("ok", "Ok.", "okay", "go on", "yes", "sure", "continue", "proceed", "go ahead", "thanks", "Thank you!", "done", "now build the pipeline").foreach {
      cont => s"still count with the later continuation '$cont'" in { askedIn(Seq("use insecure", cont)) shouldBe true }
    }

    "still count a trailing sentence of three or more words (the refinement shape)" in {
      asked("Use insecure. Connect to postgresql://db.example.com:5432/app") shouldBe true
      asked("Use insecure. Add a pipeline from postgresql://localhost:54321/app") shouldBe true
    }

    "still count the bare reply and a bare reply with a full stop" in {
      asked("insecure") shouldBe true
      asked("Insecure.") shouldBe true
    }
  }
}
