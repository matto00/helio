package com.helio.services.sources

import com.helio.services.ServiceError
import com.helio.api.protocols.sources.{CreateSourceRequest, FieldOverridePayload, RestApiConfigPayload, SqlCreateSourceRequest, SqlInferRequest}
import com.helio.api.protocols.sources.SqlSourceConfigPayload
import com.helio.services.sources.SourceService
import com.helio.domain.connectors.ConnectorAuthShape
import org.apache.pekko.actor.typed.scaladsl.adapter._
import com.helio.domain.model._
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.persistence.auth.ConnectorCredentialRepository
import com.helio.infrastructure.persistence.DbContext
import com.helio.services.auth.{EncryptedSecretBackend, EnvMasterKeyProvider}
import com.helio.testkit.HelioRouteTest
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._
import java.util.UUID

/** Service-level coverage for HEL-473: `SourceService`'s create/infer/refresh paths now dispatch
 *  through `ConnectorDriver[Config].inferSchema` (the SPI trait method, HEL-449) and the shared
 *  `SchemaInferenceFacade.toDataFields` projection instead of hand-rolling `execute`/`fetch` +
 *  inline inference. These tests confirm the observable output — including the `fetchError`
 *  early-return path and field-override handling — is unchanged after that routing swap
 *  (design.md Decision 3). `previewSql`/`previewRest` are untouched by this ticket and are not
 *  covered here. */
class SourceServiceSpec extends AnyWordSpec with Matchers with HelioRouteTest with BeforeAndAfterAll with SourceServiceSupport {

  "SourceService.createSql" should {

    "create the DataType with fields derived via the shared projection when the query succeeds" in {
      cleanDb()
      val svc     = service(restConnector(Right(JsArray())))
      val request = SqlCreateSourceRequest("Numbers", DataSourceKind.Sql, sqlConfig("SELECT 1 AS one, 'x' AS label"))

      val result = await(svc.createSql(request, user)) match {
        case Right(r) => r
        case Left(e)  => fail(s"createSql failed: $e")
      }

      result.fetchError shouldBe None
      val schema = result.inferredSchema.getOrElse(fail("expected an inferred schema")).fields
      schema.map(_.name) should contain theSameElementsAs Seq("one", "label")
      schema.find(_.name == "one").get.dataType   shouldBe "integer"
      schema.find(_.name == "label").get.dataType shouldBe "string"
    }

    "surface fetchError (not fail the request) and infer no schema when the query fails" in {
      cleanDb()
      val svc     = service(restConnector(Right(JsArray())))
      val request = SqlCreateSourceRequest("Broken", DataSourceKind.Sql, sqlConfig("SELECT * FROM definitely_not_a_real_table"))

      val result = await(svc.createSql(request, user)) match {
        case Right(r) => r
        case Left(e)  => fail(s"createSql failed: $e")
      }

      result.fetchError shouldBe defined
      result.inferredSchema shouldBe None
    }

    // HEL-952 skeptic-final-1 CR1: the create-time guard (design.md Decision 3) is the ONLY
    // thing standing between AC1's "cannot be created" and a 200-with-fetchError that silently
    // persists a row pointed at a blocked address — SqlConnectorEgressGuardSpec's
    // `checkConfigEgress` matrix never touches `SourceService`/`DataSourceRepository`, so
    // without this block the create-time guard had zero coverage. One synthetic hostname per
    // blocked class, via `resolverFor` (real `isBlocked` denylist, fake resolver) — mirrors
    // `RestConnectorEgressGuardSpec`'s "reject a baseUrl resolving to ..., persisting nothing"
    // block exactly, at the SQL create path instead of the Connector create path.
    Seq(
      "loopback"                     -> ("sql-loopback.egress-guard.test", "127.0.0.1"),
      "link-local (cloud metadata)"   -> ("sql-metadata.egress-guard.test", "169.254.169.254"),
      "RFC1918 private"               -> ("sql-private.egress-guard.test", "10.0.0.5"),
      "IPv6 unique-local"             -> ("sql-uniquelocal.egress-guard.test", "fd00::1")
    ).foreach { case (label, (host, addr)) =>
      s"reject createSql for a host resolving to $label with BadRequest, persisting nothing" in {
        cleanDb()
        val svc     = serviceWithSqlResolver(resolverFor(host, addr))
        val before  = sourceCount()
        val request = SqlCreateSourceRequest("Blocked", DataSourceKind.Sql, sqlConfig("SELECT 1").copy(host = host))

        val result = await(svc.createSql(request, user))

        result shouldBe a[Left[_, _]]
        result.left.toOption.get shouldBe a[ServiceError.BadRequest]
        sourceCount() shouldBe before
      }
    }

    // HEL-952 skeptic-final-2 non-blocking item 3: deliberately does NOT use a fake-resolved
    // real public address here (an earlier draft resolved a synthetic hostname to a real IP,
    // which meant a real outbound JDBC connect attempt in CI). `admitLocalhostSql` + real DNS
    // for the literal "localhost" hostname proves exactly the same thing — the create-time gate
    // allows a permitted host — without depending on network reachability to an address this
    // process doesn't control, and the point of this test is only that the gate does not
    // reject, not that any particular address is reachable.
    "still create the source for a host the isBlocked override admits (a permitted host)" in {
      cleanDb()
      val svc     = service(restConnector(Right(JsArray())))
      val request = SqlCreateSourceRequest("Permitted", DataSourceKind.Sql, sqlConfig("SELECT 1"))

      val result = await(svc.createSql(request, user))

      result shouldBe a[Right[_, _]]
    }
  }


  "SourceService SQL config shape (HEL-998)" should {

    Seq(
      "an unsupported dialect"              -> ((c: SqlSourceConfigPayload) => c.copy(dialect = "oracle")),
      "a database carrying a URL parameter" -> ((c: SqlSourceConfigPayload) => c.copy(database = "postgres?socketFactory=javax.net.DefaultSocketFactory"))
    ).foreach { case (label, mutate) =>
      s"reject createSql for $label with BadRequest, persisting nothing" in {
        cleanDb()
        val svc    = service(restConnector(Right(JsArray())))
        val before = sourceCount()
        val result = await(svc.createSql(SqlCreateSourceRequest("Bad", DataSourceKind.Sql, mutate(sqlConfig("SELECT 1"))), user))
        result.left.toOption.get shouldBe a[ServiceError.BadRequest]
        sourceCount() shouldBe before
      }

      s"reject inferSql for $label with BadRequest" in {
        val svc = service(restConnector(Right(JsArray())))
        await(svc.inferSql(SqlInferRequest(DataSourceKind.Sql, mutate(sqlConfig("SELECT 1"))))).left.toOption.get shouldBe a[ServiceError.BadRequest]
      }

      s"reject testSql for $label with BadRequest" in {
        val svc = service(restConnector(Right(JsArray())))
        await(svc.testSql(SqlInferRequest(DataSourceKind.Sql, mutate(sqlConfig("SELECT 1"))))).left.toOption.get shouldBe a[ServiceError.BadRequest]
      }
    }
  }

  "SourceService.createRest" should {

    "create the DataType with override-aware fields when the fetch succeeds" in {
      cleanDb()
      val json: JsValue = JsArray(
        JsObject("id" -> JsNumber(1), "label" -> JsString("a")),
        JsObject("id" -> JsNumber(2), "label" -> JsString("b"))
      )
      val svc       = service(restConnector(Right(json)))
      val overrides = Vector(FieldOverridePayload(name = "label", displayName = "Label Override", dataType = "string"))
      val request   = CreateSourceRequest("Widgets", DataSourceKind.RestApi, restConfigPayload, Some(overrides))

      val result = await(svc.createRest(request, user)) match {
        case Right(r) => r
        case Left(e)  => fail(s"createRest failed: $e")
      }

      result.fetchError shouldBe None
      val schema = result.inferredSchema.getOrElse(fail("expected an inferred schema")).fields
      schema.find(_.name == "id").get.dataType shouldBe "integer"
      val labelField = schema.find(_.name == "label").get
      labelField.displayName shouldBe "Label Override"
      labelField.dataType    shouldBe "string"
    }

    "surface fetchError and infer no schema when the fetch fails" in {
      cleanDb()
      val svc     = service(restConnector(Left("Request failed")))
      val request = CreateSourceRequest("Broken", DataSourceKind.RestApi, restConfigPayload, None)

      val result = await(svc.createRest(request, user)) match {
        case Right(r) => r
        case Left(e)  => fail(s"createRest failed: $e")
      }

      result.fetchError shouldBe Some("Request failed")
      result.inferredSchema shouldBe None
    }

    // ── HEL-826 task 2.3: immediate 400 on a GET+body create, both dual-support branches ──

    "reject a GET+body request immediately with a BadRequest via the bare-url branch, without persisting an orphaned implicit Connector" in {
      cleanDb()
      val svc     = service(restConnector(Right(JsArray())))
      val payload = restConfigPayload.copy(method = Some("GET"), body = Some("""{"a":1}"""))
      val request = CreateSourceRequest("BadBody", DataSourceKind.RestApi, payload, None)

      val countBefore = await(connectorRepo.findAll(user)).size
      val result      = await(svc.createRest(request, user))
      result.isLeft shouldBe true
      result.left.getOrElse(fail("expected Left")) shouldBe a[ServiceError.BadRequest]

      // HEL-826 evaluation-1.md cycle-2 CR1 regression: the rejectBodyOnSafeMethod check runs
      // BEFORE connectorRepo.create in the bare-url branch, so a rejected create must leave no
      // implicit Connector row behind.
      val countAfter = await(connectorRepo.findAll(user)).size
      countAfter shouldBe countBefore
    }

    "reject a GET+body request immediately with a BadRequest via the connectorId branch" in {
      cleanDb()
      val connector = await(connectorRepo.create(
        ownerId = owner, name = s"src-svc-conn-${UUID.randomUUID()}", kind = "rest_api", baseUrl = "http://example.invalid",
        config = """{"authType":"none"}""", credentialPlaintext = "", credentialName = "cred"
      ))
      val svc     = service(restConnector(Right(JsArray())))
      val payload = RestApiConfigPayload(connectorId = Some(connector.id.value), method = Some("GET"), body = Some("""{"a":1}"""))
      val request = CreateSourceRequest("BadBody2", DataSourceKind.RestApi, payload, None)

      val result = await(svc.createRest(request, user))
      result.isLeft shouldBe true
      result.left.getOrElse(fail("expected Left")) shouldBe a[ServiceError.BadRequest]
    }

    // ── HEL-845 task 1.1/2.7: reject a REST source created against a mismatched-kind Connector ──

    "reject a connectorId create when the referenced Connector is a 'sql' Connector, naming both kinds" in {
      cleanDb()
      val connector = await(connectorRepo.create(
        ownerId = owner, name = s"mismatched-sql-${UUID.randomUUID()}", kind = "sql", baseUrl = "http://example.invalid",
        config = """{"authType":"none"}""", credentialPlaintext = "", credentialName = "cred"
      ))
      val svc     = service(restConnector(Right(JsArray())))
      val payload = RestApiConfigPayload(connectorId = Some(connector.id.value), method = Some("GET"))
      val request = CreateSourceRequest("Mismatched", DataSourceKind.RestApi, payload, None)

      val result = await(svc.createRest(request, user))
      result.isLeft shouldBe true
      val err = result.left.getOrElse(fail("expected Left")) match {
        case bad: ServiceError.BadRequest => bad
        case other                        => fail(s"expected BadRequest, got $other")
      }
      err.message should include("rest_api")
      err.message should include("sql")
    }

    "still create the source when the referenced Connector is a matching 'rest_api' Connector, returning the bound connectorId" in {
      cleanDb()
      val connector = await(connectorRepo.create(
        ownerId = owner, name = s"matching-rest-${UUID.randomUUID()}", kind = "rest_api", baseUrl = "http://example.invalid",
        config = """{"authType":"none"}""", credentialPlaintext = "", credentialName = "cred"
      ))
      val svc     = service(restConnector(Right(JsArray())))
      val payload = RestApiConfigPayload(connectorId = Some(connector.id.value), method = Some("GET"))
      val request = CreateSourceRequest("Matching", DataSourceKind.RestApi, payload, None)

      val result = await(svc.createRest(request, user)) match {
        case Right(r) => r
        case Left(e)  => fail(s"createRest failed: $e")
      }

      // HEL-590 lesson: a status/Right assertion alone is not enough -- assert on the
      // actually-returned content (the bound connectorId), not merely that creation succeeded.
      val stored = await(dataSourceRepo.findAll(owner, Page(offset = 0, limit = 10))).items
        .collectFirst { case r: RestSource => r }
        .getOrElse(fail("expected a stored RestSource"))
      stored.config.connectorId shouldBe connector.id.value
      result.fetchError shouldBe None
    }

    "return the existing curated 'Connector not found' for an unresolvable connectorId, not a kind-mismatch message" in {
      cleanDb()
      val svc     = service(restConnector(Right(JsArray())))
      val payload = RestApiConfigPayload(connectorId = Some(UUID.randomUUID().toString), method = Some("GET"))
      val request = CreateSourceRequest("Unresolvable", DataSourceKind.RestApi, payload, None)

      val result = await(svc.createRest(request, user))
      result.isLeft shouldBe true
      val err = result.left.getOrElse(fail("expected Left")) match {
        case bad: ServiceError.BadRequest => bad
        case other                        => fail(s"expected BadRequest, got $other")
      }
      err.message should include("not found")
      err.message should not include "rest_api Connector"
    }

    "fail closed when connectorRepo is null and a connectorId is supplied" in {
      cleanDb()
      val svcNoRepo = new SourceService(dataSourceRepo, restConnector(Right(JsArray())))
      val payload   = RestApiConfigPayload(connectorId = Some(UUID.randomUUID().toString), method = Some("GET"))
      val request   = CreateSourceRequest("NoRepo", DataSourceKind.RestApi, payload, None)

      val result = await(svcNoRepo.createRest(request, user))
      result.isLeft shouldBe true
      result.left.getOrElse(fail("expected Left")) shouldBe a[ServiceError.BadRequest]
    }

    "the bare-url branch still synthesizes its own rest_api Connector without acquiring a kind-mismatch failure" in {
      cleanDb()
      val svc     = service(restConnector(Right(JsArray())))
      val request = CreateSourceRequest("BareUrlStillWorks", DataSourceKind.RestApi, restConfigPayload, None)

      val result = await(svc.createRest(request, user))
      result shouldBe a[Right[_, _]]
    }

    // HEL-955 design.md D4/task 3.2: a SEPARATE create-time check from the kind guard above --
    // a pending Connector of the CORRECT kind must still be refused.
    "refuse creation against a pending (correct-kind) Connector, distinctly from the kind-mismatch message" in {
      cleanDb()
      val pending = await(connectorRepo.createPending(
        ownerId = owner, name = s"pending-${UUID.randomUUID()}", kind = "rest_api", baseUrl = "http://example.invalid",
        config = """{"authType":"bearer"}"""
      ))
      val svc     = service(restConnector(Right(JsArray())))
      val payload = RestApiConfigPayload(connectorId = Some(pending.id.value), method = Some("GET"))
      val request = CreateSourceRequest("Pending", DataSourceKind.RestApi, payload, None)

      val result = await(svc.createRest(request, user))
      result.isLeft shouldBe true
      val err = result.left.getOrElse(fail("expected Left")) match {
        case bad: ServiceError.BadRequest => bad
        case other                        => fail(s"expected BadRequest, got $other")
      }
      err.message should include("pending")
      err.message should not include "rest_api' Connector"
    }

    // Evaluation-1.md CR2 / task 8.4: the ticket's own acceptance criterion -- a completed
    // Connector must actually become usable, demonstrated by SourceService's REST create path
    // itself, not merely by `isPending shouldBe false` (which re-derives the guards' own
    // predicate and proves nothing about whether `repointPendingCredential` bound a real,
    // decryptable, USABLE credential).
    "refuses createRest while the Connector is pending, then SUCCEEDS against the SAME Connector once completed" in {
      cleanDb()
      val pending = await(connectorRepo.createPending(
        ownerId = owner, name = s"round-trip-${UUID.randomUUID()}", kind = "rest_api", baseUrl = "http://example.invalid",
        config = """{"authType":"bearer"}"""
      ))
      val svc     = service(restConnector(Right(JsArray())))
      val payload = RestApiConfigPayload(connectorId = Some(pending.id.value), method = Some("GET"))
      val request = CreateSourceRequest("RoundTrip", DataSourceKind.RestApi, payload, None)

      // 1. Refused while pending.
      await(svc.createRest(request, user)).isLeft shouldBe true

      // 2. Mint a completion token and complete it with a real credential, through the SAME
      //    encrypt -> consume -> repointPendingCredential path the anonymous endpoint uses.
      val minted = await(completionService.createOrRemintPending(
        pending.name, "rest_api", pending.baseUrl, ConnectorAuthShape(authType = "bearer"), user
      )).getOrElse(fail("expected Right"))
      minted.connectorId shouldBe pending.id
      await(completionService.complete(minted.rawToken, "the-real-round-trip-secret", requestingUser = None)) shouldBe Right(())

      // 3. Now SUCCEEDS -- same connectorId, same request shape.
      val created = await(svc.createRest(request, user)) match {
        case Right(r) => r
        case Left(e)  => fail(s"createRest failed after completion: $e")
      }
      created.fetchError shouldBe None

      // 4. The bound credential is not merely present -- it decrypts back to the exact value
      //    submitted at completion (round-trip proof `isPending shouldBe false` cannot give).
      val completed = await(connectorRepo.findByIdOwned(pending.id, user)).get
      completed.isPending shouldBe false
      val credentialId = completed.credentialId.getOrElse(fail("expected a bound credentialId"))
      val credentialRepo = new ConnectorCredentialRepository(new DbContext(db, db), new EncryptedSecretBackend(new EnvMasterKeyProvider()))
      await(credentialRepo.decryptForUse(credentialId, owner)) shouldBe Some("the-real-round-trip-secret")
    }
  }
}
