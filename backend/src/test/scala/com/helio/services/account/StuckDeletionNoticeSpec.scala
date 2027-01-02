package com.helio.services.account

import com.helio.infrastructure.persistence.account.AccountDeletionJobRepository.StuckJob
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.time.{Duration, Instant}

/** HEL-2351: the text of the email about stuck account deletions, as the owner approved it. */
class StuckDeletionNoticeSpec extends AnyWordSpec with Matchers {

  private val requested = Instant.parse("2027-01-01T10:00:00Z")

  private def job(at: Instant = requested, step: Option[String] = Some("sources"), id: String = "3f0c9a52-1b7e-4c55-9d0e-2a6f0c1d8e77") =
    StuckJob(id, step, 11, at)

  private def textAfter(hours: Long): String =
    StuckDeletionNotice.message(Seq(job()), requested.plus(Duration.ofHours(hours)).plusSeconds(59 * 60)).text

  "The email about a stuck deletion" should {

    "be the approved text for one job" in {
      val message = StuckDeletionNotice.message(Seq(job()), requested.plus(Duration.ofHours(26)))
      message.subject shouldBe "Helio: an account deletion is stuck"
      message.text shouldBe
        """An account deletion is not finished.
          |
          |Job: 3f0c9a52-1b7e-4c55-9d0e-2a6f0c1d8e77
          |Stopped at step: sources
          |Waiting for: 1 day 2 hours
          |Tries so far: 11
          |Must be finished by: 31 January 2027
          |
          |Helio keeps trying. To find the cause, search the log for the job number.
          |You get this email once a day until the deletion is finished.""".stripMargin
    }

    "list several jobs under one subject that counts them" in {
      val message = StuckDeletionNotice.message(
        Seq(job(), job(requested.plus(Duration.ofHours(1)), Some("dashboards"), "second-job")), requested.plus(Duration.ofHours(26)))
      message.subject shouldBe "Helio: 2 account deletions are stuck"
      message.text shouldBe
        """2 account deletions are not finished.
          |
          |Job: 3f0c9a52-1b7e-4c55-9d0e-2a6f0c1d8e77
          |Stopped at step: sources
          |Waiting for: 1 day 2 hours
          |Tries so far: 11
          |Must be finished by: 31 January 2027
          |
          |Job: second-job
          |Stopped at step: dashboards
          |Waiting for: 1 day 1 hour
          |Tries so far: 11
          |Must be finished by: 31 January 2027
          |
          |Helio keeps trying. To find the cause, search the log for the job number.
          |You get this email once a day until the deletions are finished.""".stripMargin
    }

    "say the waiting time in whole days and hours" in {
      textAfter(24) should include("\nWaiting for: 1 day\n")
      textAfter(25) should include("\nWaiting for: 1 day 1 hour\n")
      textAfter(26) should include("\nWaiting for: 1 day 2 hours\n")
      textAfter(73) should include("\nWaiting for: 3 days 1 hour\n")
    }

    "give the date 30 days after the request, in UTC" in {
      def by(at: String): String = StuckDeletionNotice.message(Seq(job(Instant.parse(at))), Instant.parse(at).plusSeconds(86400)).text
      by("2027-01-31T12:00:00Z") should include("Must be finished by: 2 March 2027")
      by("2027-01-01T23:59:59Z") should include("Must be finished by: 31 January 2027")
      by("2027-01-02T00:00:00Z") should include("Must be finished by: 1 February 2027")
    }

    "say that a job which was never started has no step" in {
      StuckDeletionNotice.message(Seq(job(step = None)), requested.plus(Duration.ofHours(30))).text should include("\nStopped at step: none yet\n")
    }
  }
}
