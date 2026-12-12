package com.helio.services.patchsets

import com.helio.api.protocols.patchsets.{PatchSet, PatchSetProtocol}
import com.helio.domain.model.{AuthenticatedUser, UserId}
import com.helio.services.assistant.{HostKey, InlineFetchRoots, SavedHostLookup, SavedHosts, UserTypedHosts}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import scala.concurrent.duration._
import scala.concurrent.{Await, ExecutionContext, Future}

/** HEL-2007: the pure gate and the shared decisions under it, with no network and no database. The refinement egress specs prove
 *  the gate stops the real request; this pins the rules that are cheaper to state directly (ordering, first refusal, lazy and
 *  fail-closed saved-host load, which roots count as fetching). */
class RefinementPatchSetGateSpec extends AnyWordSpec with Matchers with PatchSetProtocol {

  private implicit val ec: ExecutionContext = ExecutionContext.global
  private val user = AuthenticatedUser(UserId(UUID.randomUUID().toString))

  private def rest(url: String, extra: String = ""): String =
    s"""{"type":"rest_api","name":"R","clientId":"r","restConfig":{"url":"$url","method":"GET"$extra}}"""

  // HEL-2090: distinctive values, so an absence check cannot pass or fail by accident ("ro" is inside "root"/"from").
  private val Database = "hel2090dbqxv"
  private val DbUser   = "hel2090userkzw"
  private val Password = "hel2090pwjrn"

  private def sql(host: String, port: Int, tls: Option[String] = None): String = {
    val t = tls.map(m => s""","tlsMode":"$m"""").getOrElse("")
    s"""{"type":"sql","name":"S","clientId":"s","sqlConfig":{"dialect":"postgresql","host":"$host","port":$port,"database":"$Database","user":"$DbUser","password":"$Password","query":"SELECT 1"$t}}"""
  }

  private def assertNoSqlValues(message: String): Unit = {
    val lower = message.toLowerCase
    Seq(Database, DbUser, Password).foreach(v => lower should not include v.toLowerCase)
  }

  /** A user text is the fixture entry (the real pin), second person, and names no host, port, edit path or secret. */
  private def assertUserText(text: String, fixture: String, host: String, port: String): Unit = {
    text shouldBe fixture
    text should not include host
    text should not include port
    text should not include "edits["
    text should not include "the user"
    text should not include "secret"
    text should not include "T0P"
    text should include("you")
    assertNoSqlValues(text)
  }

  private def set(roots: String*): PatchSet = setOf(Seq(roots))

  private def setOf(editRoots: Seq[Seq[String]]): PatchSet =
    patchSetFormat.read(
      s"""{"summary":"s","edits":[${editRoots.map(rs => s"""{"target":{"kind":"pipeline"},"op":"create","patch":{"name":"P","roots":[${rs.mkString(",")}]}}""").mkString(",")}]}""".parseJson
    )

  private def check(ps: PatchSet, texts: Seq[String], lookup: SavedHostLookup = SavedHostLookup.Empty): Option[GateRefusal] =
    Await.result(RefinementPatchSetGate.check(ps, user, texts, lookup), 5.seconds)

  private class CountingLookup(result: => Future[SavedHosts]) extends SavedHostLookup {
    val loads = new AtomicInteger(0)
    def load(u: AuthenticatedUser): Future[SavedHosts] = { loads.incrementAndGet(); result }
  }

  "InlineFetchRoots" should {
    "list only inline rest/sql roots of a pipeline create, with their locations" in {
      val ps = setOf(Seq(
        Seq(rest("https://a.example.com/x"), """{"sourceId":"abc"}""", """{"type":"csv","name":"C","clientId":"c"}"""),
        Seq(sql("db.example.com", 5432))
      ))
      InlineFetchRoots.of(ps).map(_.location).toList shouldBe List("edits[0].roots[0]:", "edits[1].roots[0]:")
    }

    "ignore a root that references a saved source even when it also carries an inline config" in {
      val root = """{"sourceId":"abc","type":"rest_api","name":"R","clientId":"r","restConfig":{"url":"https://a.example.com/x","method":"GET"}}"""
      InlineFetchRoots.of(set(root)).toList shouldBe empty
    }

    "ignore an edit that is not a pipeline create" in {
      val ps = patchSetFormat.read(
        """{"summary":"s","edits":[{"target":{"kind":"panel","id":"p"},"op":"update","patch":{"title":"T"}}]}""".parseJson
      )
      InlineFetchRoots.of(ps).toList shouldBe empty
    }
  }

  "RefinementPatchSetGate.check" should {

    "load no saved hosts when no root fetches" in {
      val lookup = new CountingLookup(Future.successful(SavedHosts.Empty))
      check(set("""{"sourceId":"abc"}"""), Seq("hi"), lookup) shouldBe None
      lookup.loads.get() shouldBe 0
    }

    "admit a typed host and refuse an untyped one, naming only host:port" in {
      val ps = set(rest("https://api.example.com/secret/path?token=T0P"))
      check(ps, Seq("pull https://api.example.com/other")) shouldBe None
      val gate    = check(ps, Seq("pull my data")).get
      val refusal = gate.modelText
      refusal should startWith("edits[0].roots[0]: api.example.com:443 is not a host")
      refusal should not include "T0P"
      refusal should not include "secret"
      assertUserText(gate.userText, RefusalUserTexts.restHost, "api.example.com", "443")
    }

    "give every refusal a second-person user text equal to its fixture entry, with no host, port, path or value" in {
      assertUserText(check(set(rest("https://api.example.com/secret/path?token=T0P")), Seq("go")).get.userText, RefusalUserTexts.restHost, "api.example.com", "443")
      assertUserText(check(set(sql("db.example.com", 5432)), Seq("go")).get.userText, RefusalUserTexts.sqlHost, "db.example.com", "5432")
      assertUserText(check(set(sql("db.example.com", 5432, Some("insecure"))), Seq("use postgresql://db.example.com:5432/app")).get.userText, RefusalUserTexts.sqlTls, "db.example.com", "5432")
      // an unowned connector (no host) and a Host-header override use the REST text too
      val unowned = s"""{"type":"rest_api","name":"R","clientId":"r","restConfig":{"connectorId":"${UUID.randomUUID()}","method":"GET"}}"""
      check(set(unowned), Seq("go")).get.userText shouldBe RefusalUserTexts.restHost
      val override_ = rest("https://api.example.com/x", ""","headers":{"Host":"internal.example.com"}""")
      check(set(override_), Seq("pull https://api.example.com/x")).get.userText shouldBe RefusalUserTexts.restHost
    }

    "admit a saved host and a saved connector, and refuse a connector the user does not own" in {
      val owned = UUID.randomUUID()
      val saved = SavedHostLookup.fixed(SavedHosts(Set(owned), Set(HostKey("api.example.com", 443))))
      check(set(rest("https://api.example.com/x")), Seq("go"), saved) shouldBe None
      check(set(s"""{"type":"rest_api","name":"R","clientId":"r","restConfig":{"connectorId":"$owned","method":"GET"}}"""), Seq("go"), saved) shouldBe None
      check(set(s"""{"type":"rest_api","name":"R","clientId":"r","restConfig":{"connectorId":"${UUID.randomUUID()}","method":"GET"}}"""), Seq("go"), saved).get.modelText should include(
        "an unrecognised host"
      )
    }

    "refuse a Host header override even on an admitted host" in {
      val root = rest("https://api.example.com/x", ""","headers":{"Host":"internal.example.com"}""")
      check(set(root), Seq("pull https://api.example.com/x")).get.modelText should include("api.example.com:443")
    }

    "refuse tlsMode insecure first, ahead of the host, and only when the user did not ask" in {
      val ps = set(sql("db.example.com", 5432, Some("insecure")))
      val typed = "use postgresql://db.example.com:5432/app"
      check(ps, Seq(typed)).get.modelText should (include("tlsMode") and not include "db.example.com")
      check(ps, Seq("Use insecure. Connect to postgresql://db.example.com:5432/app")) shouldBe None
      // a verify (or absent) tlsMode is a host question only
      check(set(sql("db.example.com", 5432, Some("verify"))), Seq("go")).get.modelText should include("db.example.com:5432")
    }

    "name no database, user or password in a sql host refusal" in {
      val gate = check(set(sql("db.example.com", 5432)), Seq("go")).get
      gate.modelText should include("db.example.com:5432")
      assertNoSqlValues(gate.modelText)
      assertNoSqlValues(gate.userText)
    }

    "name no database, user, password, host or port in a sql tlsMode refusal" in {
      val gate = check(set(sql("db.example.com", 5432, Some("insecure"))), Seq("use postgresql://db.example.com:5432/app")).get
      gate.modelText should include("tlsMode")
      Seq(gate.modelText, gate.userText).foreach { t =>
        assertNoSqlValues(t)
        t should not include "db.example.com"
        t should not include "5432"
      }
    }

    "report the first refused root by edit and root index" in {
      val ps = setOf(Seq(Seq(rest("https://ok.example.com/x")), Seq(rest("https://ok.example.com/y"), rest("https://bad.example.com/z"))))
      check(ps, Seq("pull https://ok.example.com/x")).get.modelText should startWith("edits[1].roots[1]: bad.example.com:443")
    }

    "fail closed to typed hosts when the saved-host lookup fails" in {
      val failing = new CountingLookup(Future.failed(new IllegalStateException("boom db-password-xyz")))
      check(set(rest("https://api.example.com/x")), Seq("go"), failing).get.modelText should include("api.example.com:443")
      check(set(rest("https://api.example.com/x")), Seq("pull https://api.example.com/x"), failing) shouldBe None
      failing.loads.get() shouldBe 2
    }

    "not let a lookup that throws synchronously escape" in {
      val throwing = new SavedHostLookup { def load(u: AuthenticatedUser): Future[SavedHosts] = throw new IllegalStateException("x") }
      check(set(rest("https://api.example.com/x")), Seq("go"), throwing).get.modelText should include("api.example.com:443")
    }
  }

  "UserTypedHosts.fromTexts" should {
    "extract exactly what `from` extracts for the message" in {
      val text = "see https://a.example.com:8443/x"
      UserTypedHosts.fromTexts(Seq(text)) shouldBe Set(HostKey("a.example.com", 8443))
      UserTypedHosts.fromTexts(Seq(text)) shouldBe UserTypedHosts.from(Seq.empty, text)
    }
  }

  "RefinementService" should {
    "reject a null SavedHostLookup at construction instead of treating it as nothing saved" in {
      an[IllegalArgumentException] should be thrownBy new RefinementService(null, null, null, null, null)
    }
  }
}
