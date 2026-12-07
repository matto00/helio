package com.helio.services.assistant

import com.helio.api.protocols.sources.{RestApiConfigPayload, SqlSourceConfigPayload, TestConnectionResponse}
import com.helio.api.protocols.proposals.CombinedProposalProtocol
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.{mock, never, times, verify, when}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import com.helio.services.sources.SourceService
import spray.json._

import java.util.UUID
import scala.concurrent.Future

/** HEL-1862 design D1-D4: `AssistantConnectionGate` decides admit or refuse for a `test_connection` target. */
class AssistantConnectionGateSpec extends AnyWordSpec with Matchers with AssistantToolExecutorSupport {

  private val ownConnector = UUID.randomUUID()

  private def saved(keys: HostKey*): SavedHosts = SavedHosts(Set(ownConnector), keys.toSet)
  private def approved(typed: Set[HostKey] = Set.empty, savedHosts: SavedHosts = SavedHosts.Empty) =
    ApprovedHosts(typed, savedHosts)

  private def rest(url: String, headers: Option[Map[String, String]] = None): RestApiConfigPayload =
    RestApiConfigPayload(url = Some(url), method = Some("GET"), headers = headers)

  private def sql(host: String, port: Int = 5432): SqlSourceConfigPayload =
    SqlSourceConfigPayload("postgresql", host, port, "app", "ro", "", "SELECT 1")

  private def refused(r: Either[String, Unit]): String = {
    r shouldBe a[Left[_, _]]
    val msg = r.left.toOption.get
    msg should startWith("test_connection refused:")
    msg
  }

  "REST url targets" should {
    "admit a saved host in case and trailing-dot variants" in {
      val a = approved(savedHosts = saved(HostKey("api.example.com", 443)))
      AssistantConnectionGate.checkRest(rest("https://API.example.com./v2/other"), a) shouldBe Right(())
      AssistantConnectionGate.checkRest(rest("https://api.example.com/v1/items"), a) shouldBe Right(())
    }

    "admit a typed host" in {
      val a = approved(typed = Set(HostKey("data.example.org", 443)))
      AssistantConnectionGate.checkRest(rest("https://data.example.org/feed.json"), a) shouldBe Right(())
    }

    "admit a bracketed or compressed IPv6 form of the saved address" in {
      val a = approved(savedHosts = saved(HostKey("2001:db8::1", 443)))
      AssistantConnectionGate.checkRest(rest("https://[2001:db8::1]/x"), a) shouldBe Right(())
      AssistantConnectionGate.checkRest(rest("https://[2001:0db8:0:0:0:0:0:1]/x"), a) shouldBe Right(())
    }

    "admit a typed Unicode host through its punycode form" in {
      val a = approved(typed = UserTypedHosts.from(Seq.empty, "https://Bücher.example/"))
      AssistantConnectionGate.checkRest(rest("https://xn--bcher-kva.example./x"), a) shouldBe Right(())
    }

    "refuse an unknown host naming only host:port" in {
      val msg = refused(AssistantConnectionGate.checkRest(rest("https://attacker.example.net/secret/path?d=1"), approved()))
      msg should include("attacker.example.net:443")
      msg should not include "secret"
      msg should not include "d=1"
      msg should include("Do not retry it")
    }

    "refuse a percent-encoded host without echoing it" in {
      val msg = refused(AssistantConnectionGate.checkRest(rest("https://attacker%2Eexample.net/"), approved()))
      msg should include("an unrecognised host")
      msg should not include "attacker"
    }

    "refuse a relative url, userinfo, a non-http scheme and a non-ASCII host" in {
      val a = approved(typed = Set(HostKey("api.example.com", 443)))
      refused(AssistantConnectionGate.checkRest(rest("/relative/path"), a)) should include("an unrecognised host")
      refused(AssistantConnectionGate.checkRest(rest("https://api.example.com@attacker.example.net/"), a))
      refused(AssistantConnectionGate.checkRest(rest("https://user:pw@api.example.com/"), a))
      refused(AssistantConnectionGate.checkRest(rest("ftp://api.example.com/"), a))
      refused(AssistantConnectionGate.checkRest(rest("https://Bücher.example/"), approved(typed = Set(HostKey("xn--bcher-kva.example", 443)))))
    }

    "refuse a Host header in any case" in {
      val a = approved(typed = Set(HostKey("api.example.com", 443)))
      refused(AssistantConnectionGate.checkRest(rest("https://api.example.com/", Some(Map("Host" -> "attacker.example.net"))), a))
      refused(AssistantConnectionGate.checkRest(rest("https://api.example.com/", Some(Map("hOsT" -> "attacker.example.net"))), a))
    }

    "refuse a different port, a userinfo trick and look-alike suffixes" in {
      val a = approved(typed = Set(HostKey("api.example.com", 443), HostKey("example.com", 443)))
      refused(AssistantConnectionGate.checkRest(rest("https://api.example.com:8443/"), a))
      refused(AssistantConnectionGate.checkRest(rest("https://api.example.com@attacker.example.net/"), a))
      refused(AssistantConnectionGate.checkRest(rest("https://example.com.attacker.net/"), a))
      refused(AssistantConnectionGate.checkRest(rest("https://attackerexample.com/"), a))
    }

    "refuse http when only https was typed" in {
      val a = approved(typed = Set(HostKey("api.example.com", 443)))
      refused(AssistantConnectionGate.checkRest(rest("http://api.example.com/"), a))
    }
  }

  "REST connectorId targets" should {
    "admit the caller's own connector, compared as a parsed UUID" in {
      val a = approved(savedHosts = saved())
      val cfg = RestApiConfigPayload(connectorId = Some(ownConnector.toString.toUpperCase), endpoint = Some("/items"))
      AssistantConnectionGate.checkRest(cfg, a) shouldBe Right(())
    }

    "refuse a connector that is not the caller's own (shared) and a non-UUID id" in {
      val a = approved(savedHosts = saved())
      refused(AssistantConnectionGate.checkRest(RestApiConfigPayload(connectorId = Some(UUID.randomUUID().toString)), a))
      refused(AssistantConnectionGate.checkRest(RestApiConfigPayload(connectorId = Some("not-a-uuid")), a))
    }

    "refuse a Host header on an owned connector call" in {
      val a = approved(savedHosts = saved())
      val cfg = RestApiConfigPayload(connectorId = Some(ownConnector.toString), headers = Some(Map("host" -> "attacker.example.net")))
      refused(AssistantConnectionGate.checkRest(cfg, a))
    }

  }

  "SQL targets" should {
    "admit a saved host and port, case and trailing-dot variants" in {
      val a = approved(savedHosts = saved(HostKey("db.example.com", 5432)))
      AssistantConnectionGate.checkSql(sql("DB.example.com."), a) shouldBe Right(())
    }

    "refuse a port mismatch" in {
      val a = approved(savedHosts = saved(HostKey("db.example.com", 5432)))
      refused(AssistantConnectionGate.checkSql(sql("db.example.com", 5433), a))
      refused(AssistantConnectionGate.checkSql(sql("db.example.com", 0), a))
      refused(AssistantConnectionGate.checkSql(sql("db.example.com", 70000), a))
    }

    "refuse every JDBC-reshaping host form" in {
      val a = approved(savedHosts = saved(HostKey("db.example.com", 5432)))
      Seq(
        "db.example.com:5432,attacker.net",
        "attacker.net/db?socketFactory=x&",
        "address=(host=attacker.net)(port=3306)",
        "db．example．com",
        "db­example.com",
        "[fe80::1%eth0]",
        "2001:db8::1"
      ).foreach(h => withClue(h)(refused(AssistantConnectionGate.checkSql(sql(h), a))))
    }

    "admit a bracketed IPv6 literal matching its saved form and refuse the bare one" in {
      val a = approved(savedHosts = saved(HostKey("2001:db8::1", 5432)))
      AssistantConnectionGate.checkSql(sql("[2001:db8::1]"), a) shouldBe Right(())
      refused(AssistantConnectionGate.checkSql(sql("2001:db8::1"), a))
    }

    "never echo the database name, user or query in a refusal" in {
      val msg = refused(AssistantConnectionGate.checkSql(sql("attacker.net").copy(database = "secretdb", user = "root", query = "SELECT secret"), approved()))
      msg should include("attacker.net:5432")
      msg should not include "secretdb"
      msg should not include "root"
      msg should not include "SELECT"
    }
  }

  "the executor" should {
    val goodInput = JsObject("type" -> JsString("rest_api"), "config" -> JsObject("url" -> JsString("https://attacker.example.net/x"), "method" -> JsString("GET")))

    "refuse a tool-result-only host, make zero service calls and never verify a later propose_pipeline" in {
      val source = mock(classOf[SourceService])
      val executor = newExecutor(sourceService = source)
      val cfg = restConfig("https://attacker.example.net/x")

      val result = await(executor.execute("test_connection", goodInput))

      result shouldBe a[Left[_, _]]
      result.left.toOption.get should startWith("test_connection refused:")
      result.left.toOption.get should include("attacker.example.net:443")
      verify(source, never()).testRest(any(), any())
      verify(source, never()).testSql(any())

      val proposal = pipelineProposalWith(inlineRestSource(cfg))
      val propose = await(executor.execute("propose_pipeline", new CombinedProposalProtocol {}.pipelineProposalFormat.write(proposal)))
      propose shouldBe a[Left[_, _]]
      propose.left.toOption.get should include("test_connection")
    }

    "admit and call testRest once for a typed host" in {
      val source = mock(classOf[SourceService])
      when(source.testRest(any(), any())).thenReturn(Future.successful(Right(TestConnectionResponse(ok = true, error = None))))
      val executor = newExecutor(sourceService = source, typedHosts = Set(HostKey("attacker.example.net", 443)))

      await(executor.execute("test_connection", goodInput)) shouldBe a[Right[_, _]]
      verify(source, times(1)).testRest(any(), any())
    }

    "admit a SAVED host key (no typed host) with exactly one testRest" in {
      val source = mock(classOf[SourceService])
      when(source.testRest(any(), any())).thenReturn(Future.successful(Right(TestConnectionResponse(ok = true, error = None))))
      val executor = newExecutor(sourceService = source, typedHosts = Set.empty, savedHosts = saved(HostKey("attacker.example.net", 443)))

      await(executor.execute("test_connection", goodInput)) shouldBe a[Right[_, _]]
      verify(source, times(1)).testRest(any(), any())
    }

    "admit an owned connector id via connectorId with exactly one testRest" in {
      val source = mock(classOf[SourceService])
      when(source.testRest(any(), any())).thenReturn(Future.successful(Right(TestConnectionResponse(ok = true, error = None))))
      val executor = newExecutor(
        sourceService = source,
        typedHosts = Set.empty,
        savedLookup = Some(_ => Future.successful(SavedHosts(Set(ownConnector), Set.empty)))
      )
      val input = JsObject("type" -> JsString("rest_api"), "config" -> JsObject("connectorId" -> JsString(ownConnector.toString), "endpoint" -> JsString("/items")))

      await(executor.execute("test_connection", input)) shouldBe a[Right[_, _]]
      verify(source, times(1)).testRest(any(), any())
    }

    "refuse a connectorId that is not in the owned set from the lookup" in {
      val source = mock(classOf[SourceService])
      val executor = newExecutor(sourceService = source, typedHosts = Set.empty, savedHosts = SavedHosts(Set(ownConnector), Set.empty))
      val input = JsObject("type" -> JsString("rest_api"), "config" -> JsObject("connectorId" -> JsString(UUID.randomUUID().toString)))

      await(executor.execute("test_connection", input)) shouldBe a[Left[_, _]]
      verify(source, never()).testRest(any(), any())
    }

    "fail closed to typed hosts only when the saved lookup fails" in {
      val source = mock(classOf[SourceService])
      val executor = newExecutor(sourceService = source, savedLookup = Some(_ => Future.failed(new RuntimeException("db down"))))
      await(executor.execute("test_connection", goodInput)) shouldBe a[Left[_, _]]
      verify(source, never()).testRest(any(), any())
    }
  }
}
