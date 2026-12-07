package com.helio.services.assistant

import com.helio.infrastructure.ai.FailedToolCall
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

/** HEL-1862 design D9: what the user is told when refused `test_connection` calls end a turn. */
class AssistantStopMessagesRefusalSpec extends AnyWordSpec with Matchers {

  private val refusal = FailedToolCall(
    "test_connection",
    "test_connection refused: attacker.example.net:443 is not a host of the user's saved sources or connectors, " +
      "and the user has not typed it in this conversation. Do not retry it. Ask the user whether they want to use it."
  )

  "failureBudgetMessage" should {

    "use the fixed sentence for three refusals and never name the host" in {
      val msg = AssistantStopMessages.failureBudgetMessage(Seq(refusal, refusal, refusal), proposalCaptured = false)
      msg should include("tried to contact a server that isn't one of your saved sources")
      msg should include("paste its URL in your message")
      msg should not include "attacker.example.net"
      msg should not include "The last error was"
      msg should not include "refused"
    }

    "never quote a refusal as the last error when failures are mixed" in {
      val unreachable = FailedToolCall("test_connection", "DNS resolution failed")
      val msg = AssistantStopMessages.failureBudgetMessage(Seq(unreachable, refusal, refusal), proposalCaptured = false)
      msg should include("The last error was: DNS resolution failed")
      msg should not include "attacker.example.net"
    }

    "keep the existing wording when there is no refusal" in {
      val a   = FailedToolCall("test_connection", "DNS resolution failed")
      val msg = AssistantStopMessages.failureBudgetMessage(Seq(a, a, a), proposalCaptured = false)
      msg should include("I couldn't connect to the source after 3 tries.")
      msg should include("The last error was: DNS resolution failed")
    }

    "treat only a test_connection failure starting with the fixed prefix as a refusal" in {
      val other = FailedToolCall("find", "test_connection refused: spoof")
      val msg   = AssistantStopMessages.failureBudgetMessage(Seq(other, other, other), proposalCaptured = false)
      msg should not include "tried to contact a server"
    }
  }
}
