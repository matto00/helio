package com.helio.api.routes.googlesheets

import ch.qos.logback.classic.Level
import com.helio.domain.connectors.LargeReadGate
import com.helio.domain.model.UserId
import com.helio.services.googlesheets.{GoogleSheetsScopes, GoogleTokenException, GoogleTokenGrant}
import com.helio.testsupport.{FeatureFlagTestSupport, RootLogCapture}
import com.helio.testsupport.twitch.Answer
import org.apache.pekko.http.scaladsl.model._
import org.scalatest.concurrent.Eventually
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import scala.concurrent.{Future, Promise}
import scala.concurrent.duration.DurationInt

/** HEL-2293 / HEL-2313: what a read says when Google refuses one sheet or its header repeats a name, what the server log keeps of it, and
 *  what the grant reads as after a `401`. */
class GoogleSheetsRefusalSpec extends AnyWordSpec with Matchers with Eventually with GoogleSheetsReadFixture {

  implicit override val patienceConfig: PatienceConfig = PatienceConfig(timeout = 10.seconds, interval = 20.millis)

  private val NoAccess =
    "The Google account of the source's owner can't open this sheet. The source's owner can share the sheet with that account, or preview the source under Sources and reconnect Google Sheets with an account that can open it"
  private val NotFound =
    "Google Sheets can't find this sheet; it may have been deleted. The source's owner can restore it in Google Drive, or choose another sheet in the source's settings, under Sources"
  private val WrongRange =
    "Google Sheets can't read this tab and range. The source's owner can check both in the source's settings, under Sources. An Excel file has to be saved as a Google Sheet first"
  private val Repeated = "The header cells 1 and 3 have the same name. Each column needs its own name"

  private val TooMany = "Google Sheets is getting too many requests right now; try again in a few minutes"

  private val causes = Seq("403" -> NoAccess, "404" -> NotFound, "400" -> WrongRange, "dupHeader" -> Repeated)

  private def grantStatus: Answer = send(HttpMethods.GET, "/api/google-sheets/oauth")

  private def preview(r: Rig): Answer = send(HttpMethods.GET, s"/api/sources/${r.sourceId}/preview")

  "a read Google refuses, or whose header repeats a name" should {
    causes.foreach { case (mode, text) =>
      s"end in its own fixed text on every surface ($mode)" in {
        val r = rig()
        everySurface(r, text, 422)(_ => sheetsMode = mode)
      }

      s"tell the same to an editor of a shared pipeline ($mode)" in {
        val r = rig()
        shareWithEditorB(r)
        everySurface(r, text, 422, sessionB)(_ => sheetsMode = mode)
      }

      s"end in the same text on infer, a connection test and a create ($mode)" in {
        val r = rig()
        sheetsMode = mode
        requests.clear()
        val infer = draft("infer", r.connectorId)
        val test  = draft("test", r.connectorId)
        summary("infer", infer, text) shouldBe "infer: 422 message"
        // A connection test reads the status only, never the rows, so a repeated header is not its concern.
        if (mode != "dupHeader") {
          summary("connection test", test, text) shouldBe "connection test: 200 message"
          test.json.fields("ok") shouldBe JsFalse
        }
        val created = createSource(r.connectorId, "Refused at create")
        created.status shouldBe 201
        field(created, "fetchError") shouldBe text
        requests.size shouldBe 3
        // The create's answer also holds the source's own config, so only its error is checked.
        leaksNothing(infer.body + test.body + field(created, "fetchError"))
      }
    }
  }

  "a read Google is too busy for" should {
    "end in the busy text on infer, a connection test and a create, after one request each" in {
      val r = rig()
      sheetsMode = "429"
      requests.clear()
      val infer   = draft("infer", r.connectorId)
      val test    = draft("test", r.connectorId)
      val created = createSource(r.connectorId, "Busy at create")
      summary("infer", infer, TooMany) shouldBe "infer: 503 retry-after=10 message"
      summary("connection test", test, TooMany) shouldBe "connection test: 200 message"
      test.json.fields("ok") shouldBe JsFalse
      created.status shouldBe 201
      field(created, "fetchError") shouldBe TooMany
      requests.size shouldBe 3
      leaksNothing(infer.body + test.body + field(created, "fetchError"))
    }
  }

  "the server log of a refused read" should {
    def logged[A](body: => A): (A, Vector[String]) = RootLogCapture.during(body, Level.INFO)
    // The older lines of a run and a connection test name the source or the host; nothing from the sheet or Google is on any line.
    def holdsNothingOfTheSheet(lines: Vector[String]): Unit = {
      Seq(StubGoogleTokenClient.AccessToken1, StubGoogleTokenClient.AccessToken2, StubGoogleTokenClient.RefreshToken1,
        SpreadsheetId, Tab, ColumnName, GoogleWords).foreach(secret => lines.mkString("\n") should not include secret)
      ()
    }

    Seq("400", "401", "403", "404", "429", "500").foreach { mode =>
      s"name the Connector and Google's $mode once, and nothing a text may not hold, a connection test included" in {
        val r = rig()
        sheetsMode = mode
        val line = s"Google Sheets refused a read: connector=${r.connectorId} status=$mode"
        Seq[(String, () => Answer)]("preview" -> (() => preview(r)), "connection test" -> (() => draft("test", r.connectorId)))
          .foreach { case (surface, call) =>
            connected()
            val (_, lines) = logged(call())
            withClue(s"$surface: ${lines.mkString("\n")}\n") {
              lines.filter(_.startsWith("Google Sheets refused a read")) shouldBe Vector(line)
              holdsNothingOfTheSheet(lines)
            }
          }
      }
    }

    "say which header cells repeat, without the name" in {
      val r = rig()
      sheetsMode = "dupHeader"
      val (_, lines) = logged(preview(r))
      val refusals   = lines.filter(_.startsWith("A header row was refused"))
      refusals shouldBe Vector(s"A header row was refused: $Repeated")
      refusals.mkString should not include r.sourceName
      holdsNothingOfTheSheet(lines)
    }
  }

  /** Waits out the check in flight for the first user, if any; with none, checks a token nobody holds, which asks Google nothing. */
  private def checkEnded(token: String = "a-token-nobody-holds"): Unit =
    await(api.googleSheetsTokenProvider.refused(UserId(userIdA), token))

  "the grant status after Google answered 401" should {
    "read as not connected when the refresh says the grant is revoked" in {
      val r = rig()
      ageGrant()
      invalidGrant()
      sheetsMode = "401"
      summary("preview", preview(r), Reconnect) shouldBe "preview: 422 message"
      eventually(grantStatus.json shouldBe JsObject("connected" -> JsFalse))
      stub.refreshCalls.size shouldBe 1
    }

    "stay connected, with the new token stored, when the refresh works" in {
      val r = rig()
      ageGrant()
      sheetsMode = "401"
      summary("preview", preview(r), Reconnect) shouldBe "preview: 422 message"
      eventually(stub.refreshCalls.size shouldBe 1)
      checkEnded()
      grantStatus.json.fields("connected") shouldBe JsTrue
      stub.refreshCalls.size shouldBe 1
    }

    "leave a grant that replaced the refused token alone" in {
      val r = rig()
      invalidGrant()
      sheetsMode = "401 after a reconnect"
      summary("preview", preview(r), Reconnect) shouldBe "preview: 422 message"
      // The read does not wait for its check: asking again with the refused token is the same check, awaited.
      checkEnded()
      // HEL-2331: without this the reconnect's own write would hold the check back, and a missing token comparison would not show.
      ageGrant()
      checkEnded(StubGoogleTokenClient.AccessToken1)
      grantStatus.json.fields("connected") shouldBe JsTrue
      stub.refreshCalls.size shouldBe 0
    }
  }

  "the check of a refused token" should {
    "start one refresh for many reads refused at the same moment" in {
      val r       = rig()
      ageGrant()
      val refresh = Promise[GoogleTokenGrant]()
      stub.onRefresh = _ => refresh.future
      together = 6
      sheetsMode = "401 together"
      val test = JsObject("connectorId" -> JsString(r.connectorId), "parameters" -> parameters).compactPrint
      val reads = (1 to 3).map(_ => sendAsync(HttpMethods.GET, s"/api/sources/${r.sourceId}/preview")) ++
        (1 to 3).map(_ => sendAsync(HttpMethods.POST, "/api/sources/test", Some(test)))
      reads.map(await(_)).foreach(answer => answer.body should include(Reconnect))
      eventually(stub.refreshCalls.size should be >= 1)
      grantStatus.status shouldBe 200
      stub.refreshCalls.size shouldBe 1
      refresh.success(GoogleTokenGrant(StubGoogleTokenClient.AccessToken2, None, 3600L, GoogleSheetsScopes.Readonly))
    }

    // The permit wait (1 s) is what tells a read that waits for the check from one that does not: nothing here sleeps.
    "hold up neither the refused read nor another source's read that needs the same permit" in {
      val r = rig()
      ageGrant()
      secondOwnerConnected()
      val mine   = largeSource(sessionA)
      val theirs = largeSource(sessionB)
      val refresh = Promise[GoogleTokenGrant]()
      stub.onRefresh = _ => refresh.future
      serve(readRoutes(largeReadGate = new LargeReadGate(1, 1.second)))
      sheetsMode = "401 for the first owner"
      val refused = sendAsync(HttpMethods.GET, s"/api/sources/$mine/preview")
      eventually(stub.refreshCalls.size shouldBe 1)
      val other = send(HttpMethods.GET, s"/api/sources/$theirs/preview", session = sessionB)
      withClue(other.body)(other.status shouldBe 200)
      await(refused).body should include(Reconnect)
      refresh.isCompleted shouldBe false
    }

    /** One refused read, and the check it starts (or the one the stored token would start) waited out. */
    def refusedRead(r: Rig, stored: String): Unit = {
      summary("preview", preview(r), Reconnect) shouldBe "preview: 422 message"
      checkEnded(stored)
    }

    "start one refresh in 10 minutes while Google keeps refusing the refreshed tokens" in {
      val r = rig()
      ageGrant()
      sheetsMode = "401"
      refusedRead(r, StubGoogleTokenClient.AccessToken1)
      eventually(stub.refreshCalls.size shouldBe 1)
      checkEnded()
      (1 to 3).foreach(_ => refusedRead(r, StubGoogleTokenClient.AccessToken2))
      stub.refreshCalls.size shouldBe 1
      ageGrant()
      refusedRead(r, StubGoogleTokenClient.AccessToken2)
      eventually(stub.refreshCalls.size shouldBe 2)
    }

    "wait the same 10 minutes after a check that failed or threw" in {
      val failures: Seq[String => Future[GoogleTokenGrant]] = Seq(
        _ => Future.failed(GoogleTokenException(500, None)),
        _ => throw new RuntimeException("the token client threw")
      )
      failures.foreach { answer =>
        val r = rig()
        ageGrant()
        sheetsMode = "401"
        stub.onRefresh = answer
        refusedRead(r, StubGoogleTokenClient.AccessToken1)
        eventually(stub.refreshCalls.size shouldBe 1)
        checkEnded()
        refusedRead(r, StubGoogleTokenClient.AccessToken1)
        stub.refreshCalls.size shouldBe 1
        ageGrant()
        refusedRead(r, StubGoogleTokenClient.AccessToken1)
        eventually(stub.refreshCalls.size shouldBe 2)
        checkEnded()
      }
    }
  }

  "a read while the flag is off" should {
    "be refused at the route before Google is asked" in {
      val r = rig()
      serve(readRoutes(FeatureFlagTestSupport.sheetsOff))
      requests.clear()
      val off = "Google Sheets is turned off for this account. The source and its data are kept."
      summary("preview", preview(r), off) shouldBe "preview: 422 message"
      summary("refresh", send(HttpMethods.POST, s"/api/sources/${r.sourceId}/refresh"), off) shouldBe "refresh: 422 message"
      draft("infer", r.connectorId).status shouldBe 403
      draft("test", r.connectorId).status shouldBe 403
      createSource(r.connectorId, "Off").status shouldBe 403
      requests.size shouldBe 0
      stub.refreshCalls.size shouldBe 0
    }
  }
}
