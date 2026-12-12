package com.helio.services.patchsets

import com.helio.api.protocols.patchsets.{RefinementRequest, RefinementTarget}
import com.helio.domain.connectors.RestApiConnectorDriver
import com.helio.domain.model.AuthenticatedUser
import com.helio.infrastructure.ai.{ClaudeClient, ClaudeConfig}
import com.helio.infrastructure.persistence.auth.ConnectorCredentialRepository
import com.helio.infrastructure.persistence.sources.ConnectorRepository
import com.helio.services.ServiceError
import com.helio.services.assistant.{HostKey, SavedHostLookup, SavedHosts}
import com.helio.services.auth.{EncryptedSecretBackend, EnvMasterKeyProvider}
import com.helio.services.dashboards.DashboardService.CreateDashboardInput
import com.helio.services.proposals.{AuthoringError, AuthoringErrorKind}
import com.helio.services.ratelimit.SourceFetchBudget
import com.helio.services.sources.SourceService
import com.helio.testkit.{HelioRouteTest, TempDirectorySupport}
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

/** HEL-2007: a refinement patch set's inline `rest_api`/`sql` pipeline-create root reaches only a host the user saved or typed,
 *  and never turns TLS verification off unless the user asked. Scripted model transport, no API key. "No request" is observed at
 *  the network level ([[RefinementEgressFixture]]), and EVERY zero case is paired with a control that differs only in the
 *  admitting factor and shows at least one request, so a zero never comes from the egress guard or an earlier validation failure. */
class RefinementHostGateSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with BeforeAndAfterAll
    with TempDirectorySupport
    with RefinementServiceSupport {

  private val fx = new RefinementEgressFixture()

  override def afterAll(): Unit = { fx.stop(); super.afterAll() }

  private def serviceFor(transport: FakeClaudeTransport, lookup: SavedHostLookup = SavedHostLookup.Empty): RefinementService = {
    val driver = new RestApiConnectorDriver(resolveHost = fx.resolveHost, isBlocked = fx.isBlocked)(typedSystem)
    val connectorRepo = new ConnectorRepository(dbCtx, new ConnectorCredentialRepository(dbCtx, new EncryptedSecretBackend(new EnvMasterKeyProvider())))(routeEc)
    val source = new SourceService(dataSourceRepo, driver, connectorRepo = connectorRepo, sqlResolveHost = fx.resolveHost, sqlIsBlocked = fx.isBlocked)(routeEc)
    val preview = new PatchSetPreviewService(
      panelRepo, dashboardRepo, dataSourceRepo, pipelineRepo, pipelineStepRepo, accessCheckerFixture, outputRepoFixture, source, SourceFetchBudget.default()
    )(routeEc)
    val client = new ClaudeClient(ClaudeConfig("sk-ant-test", "claude-test", 1.0, 4096, 100000), transport)(routeEc)
    new RefinementService(refinementGrounding, preview, client, conversationRepo, lookup)(routeEc)
  }

  private def restRoot(url: String): String =
    s"""{"type":"rest_api","name":"R","clientId":"r0","restConfig":{"url":"$url","method":"GET"}}"""

  private def sqlRoot(tlsMode: Option[String] = None): String = {
    val tls = tlsMode.map(m => s""","tlsMode":"$m"""").getOrElse("")
    s"""{"type":"sql","name":"S","clientId":"r0","sqlConfig":{"dialect":"postgresql","host":"${fx.sqlHost}","port":${fx.sqlPort},"database":"$SqlDatabase","user":"$SqlUser","password":"$SqlPassword","query":"SELECT 1"$tls}}"""
  }

  // HEL-2090: distinctive values, so an absence check cannot pass or fail by accident ("ro" is inside "root"/"from").
  private val SqlDatabase = "hel2090dbqxv"
  private val SqlUser     = "hel2090userkzw"
  private val SqlPassword = "hel2090pwjrn"

  private def assertNoSqlValues(message: String): Unit = {
    val lower = message.toLowerCase
    Seq(SqlDatabase, SqlUser, SqlPassword).foreach(v => lower should not include v.toLowerCase)
  }

  private def pipelineCreate(root: String): String =
    s"""{"summary":"Add a pipeline","edits":[{"target":{"kind":"pipeline"},"op":"create","patch":{"name":"P","roots":[$root]}}]}"""

  private def transportOf(texts: String*): FakeClaudeTransport = new FakeClaudeTransport(texts.map(cannedResponse).toVector)

  private def ask(service: RefinementService, user: AuthenticatedUser, dashboardId: String, message: String, conversationId: Option[String] = None) =
    await(service.refine(RefinementRequest(RefinementTarget("dashboard", dashboardId), message, conversationId), user))

  private def refused(result: Either[AuthoringError, _]): String = {
    result.isLeft shouldBe true
    val err = result.swap.toOption.get
    err.kind shouldBe Some(AuthoringErrorKind.InvalidProposal)
    err.serviceError shouldBe a[ServiceError.UnprocessableEntity]
    err.serviceError.message
  }

  /** A dashboard whose NAME carries the fixture URL: it reaches the model through the server's grounding, never through the user. */
  private def namedDashboard(user: AuthenticatedUser) =
    await(dashboardService.create(CreateDashboardInput(Some(s"Board ${fx.restUrl()}")), user))._1

  private def lines(transport: FakeClaudeTransport): String = transport.sendRequests.map(_.toString).mkString("\n")

  /** ONLY the last message of the second request: the repair user message, which is the model-text guarantee. */
  private def assertRepairMessageIsModelText(transport: FakeClaudeTransport, hostPort: String, userText: String): Unit = {
    transport.sendRequests should have size 2
    val repair = transport.sendRequests(1).messages.last.content
    repair should include(hostPort)
    repair should include("edits[0].roots[0]:")
    repair should not include userText
  }

  "an inline rest_api root" should {

    "make no request to a host the user never typed, and refuse with a value-free message (control: typed host)" in {
      val user = newUser(); val dash = createDashboardFor(user)
      val url  = fx.restUrl("/secret/path?token=SECRET")
      fx.reset()
      val transport = transportOf(pipelineCreate(restRoot(url)), pipelineCreate(restRoot(url)))
      val message   = refused(ask(serviceFor(transport), user, dash.id.value, "Add a pipeline that pulls my orders data"))

      fx.httpRequests shouldBe 0
      transport.sendInvocations.get() shouldBe 2
      message shouldBe RefusalUserTexts.restHost
      message should not include s"${fx.name}:${fx.httpPort}"
      message should not include "edits["
      message should not include "SECRET"
      message should not include "/secret/path"
      message should not include "test_connection"

      fx.reset()
      val controlTransport = transportOf(pipelineCreate(restRoot(fx.restUrl())))
      val controlResult    = ask(serviceFor(controlTransport), user, dash.id.value, s"Add a pipeline that pulls ${fx.restUrl()}")
      controlResult.isRight shouldBe true
      fx.httpRequests should be >= 1
    }

    "admit a saved host the user did not type, and refuse the same root with no saved host" in {
      val user   = newUser(); val dash = createDashboardFor(user)
      val saved  = SavedHostLookup.fixed(SavedHosts(Set.empty, Set(HostKey(fx.name, fx.httpPort))))
      val create = pipelineCreate(restRoot(fx.restUrl()))
      fx.reset()
      refused(ask(serviceFor(transportOf(create, create)), user, dash.id.value, "Add a pipeline that pulls my orders data"))
      fx.httpRequests shouldBe 0

      val admitted = ask(serviceFor(transportOf(create), saved), user, dash.id.value, "Add a pipeline that pulls my orders data")
      admitted.isRight shouldBe true
      fx.httpRequests should be >= 1
    }

    "refuse a host that appears only in grounding the server wrote (turn 1) and admit it once the user types it" in {
      val user = newUser()
      val dash = namedDashboard(user)
      val create = pipelineCreate(restRoot(fx.restUrl()))
      fx.reset()
      val transport = transportOf(create, create)
      refused(ask(serviceFor(transport), user, dash.id.value, "Add a pipeline from my data"))
      lines(transport) should include(fx.name) // precondition: the host really is in the model's context
      fx.httpRequests shouldBe 0

      val typed = ask(serviceFor(transportOf(create)), user, dash.id.value, s"Add a pipeline from ${fx.restUrl()}")
      typed.isRight shouldBe true
      fx.httpRequests should be >= 1
    }

    "refuse a grounding-only host on a continuation turn (it sits in the persisted turn-1 history) and admit it when typed" in {
      val user = newUser()
      val dash = namedDashboard(user)
      val panel = createPanelFor(dash.id, user)
      val create = pipelineCreate(restRoot(fx.restUrl()))
      val first  = ask(serviceFor(transportOf(panelUpdateJson(panel.id.value, "T"))), user, dash.id.value, "Rename the panel")
      val convId = first.toOption.get.conversationId

      fx.reset()
      val transport = transportOf(create, create)
      refused(ask(serviceFor(transport), user, dash.id.value, "Now add a pipeline from my data", Some(convId)))
      lines(transport) should include(fx.name)
      fx.httpRequests shouldBe 0

      val typed = ask(serviceFor(transportOf(create)), user, dash.id.value, s"Now add a pipeline from ${fx.restUrl()}", Some(convId))
      typed.isRight shouldBe true
      fx.httpRequests should be >= 1
    }

    "still refuse a repaired patch set that repeats the host the repair prompt named (server-written text is not the user's)" in {
      val user = newUser(); val dash = createDashboardFor(user)
      val create    = pipelineCreate(restRoot(fx.restUrl()))
      val transport = transportOf(create, create)
      fx.reset()
      refused(ask(serviceFor(transport), user, dash.id.value, "Add a pipeline that pulls my orders data"))
      transport.sendRequests should have size 2
      transport.sendRequests(1).toString should include(s"${fx.name}:${fx.httpPort}")
      fx.httpRequests shouldBe 0
    }

    "send the model a repair message that names the refused host and path, and never the user text" in {
      val user = newUser(); val dash = createDashboardFor(user)
      val create    = pipelineCreate(restRoot(fx.restUrl()))
      val transport = transportOf(create, create)
      refused(ask(serviceFor(transport), user, dash.id.value, "Add a pipeline that pulls my orders data"))
      assertRepairMessageIsModelText(transport, s"${fx.name}:${fx.httpPort}", RefusalUserTexts.restHost)
    }

    "accept a repaired patch set that drops the refused root" in {
      val user = newUser(); val dash = createDashboardFor(user); val panel = createPanelFor(dash.id, user)
      val transport = transportOf(pipelineCreate(restRoot(fx.restUrl())), panelUpdateJson(panel.id.value, "Fixed"))
      fx.reset()
      val result = ask(serviceFor(transport), user, dash.id.value, "Add a pipeline that pulls my orders data")
      result.isRight shouldBe true
      fx.httpRequests shouldBe 0
    }
  }

  "an inline sql root" should {

    "open no connection to a host the user never typed (control: typed host)" in {
      val user = newUser(); val dash = createDashboardFor(user)
      val create = pipelineCreate(sqlRoot())
      fx.reset()
      val transport = transportOf(create, create)
      val message = refused(ask(serviceFor(transport), user, dash.id.value, "Add a pipeline from my database"))
      fx.sqlAccepts shouldBe 0
      message shouldBe RefusalUserTexts.sqlHost
      message should not include s"${fx.sqlHost}:${fx.sqlPort}"
      assertNoSqlValues(message)
      assertRepairMessageIsModelText(transport, s"${fx.sqlHost}:${fx.sqlPort}", RefusalUserTexts.sqlHost)

      ask(serviceFor(transportOf(create)), user, dash.id.value, s"Add a pipeline from ${fx.sqlUrl}")
      fx.sqlAccepts should be >= 1
    }

    "open no connection with tlsMode insecure unless the user asked, even for an admitted host (control: consent)" in {
      val user = newUser(); val dash = createDashboardFor(user)
      val create = pipelineCreate(sqlRoot(Some("insecure")))
      fx.reset()
      val message = refused(ask(serviceFor(transportOf(create, create)), user, dash.id.value, s"Add a pipeline from ${fx.sqlUrl}"))
      fx.sqlAccepts shouldBe 0
      message shouldBe RefusalUserTexts.sqlTls
      message should not include "Do not retry"
      assertNoSqlValues(message)
      message should not include fx.sqlHost
      message should not include fx.sqlPort.toString

      ask(serviceFor(transportOf(create)), user, dash.id.value, s"Use insecure. Add a pipeline from ${fx.sqlUrl}")
      fx.sqlAccepts should be >= 1
    }
  }
}
