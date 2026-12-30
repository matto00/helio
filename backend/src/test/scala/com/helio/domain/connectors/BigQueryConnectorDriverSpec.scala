package com.helio.domain.connectors

import com.google.api.client.testing.http.{MockHttpTransport, MockLowLevelHttpRequest, MockLowLevelHttpResponse}
import com.google.auth.http.HttpTransportFactory
import com.helio.domain.model.{BigQuerySourceConfig, DataFieldType, UserId}
import org.apache.pekko.http.scaladsl.model.{HttpResponse, StatusCodes}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import java.net.InetAddress
import scala.concurrent.duration._
import scala.jdk.CollectionConverters._
import scala.concurrent.{Await, Future}
import scala.util.Success

/** HEL-527: the BigQuery driver against a local stub built from the v2 discovery document. The two override hooks are the owner-accepted
 *  seams: `apiBase` (the stub's address) and `accessToken` (no token endpoint); `loadKey` replaces the credential-repository decrypt. */
class BigQueryConnectorDriverSpec extends AnyWordSpec with Matchers with BigQueryStub {

  private val GiB = 1073741824L

  private class TestDriver(
      token: Future[Either[String, String]] = Future.successful(Right("test-token")),
      total: FiniteDuration = 30.seconds,
      keyText: => String = validKeyJson
  ) extends BigQueryConnectorDriver(null, (_: String) => Success(Array(InetAddress.getByName("127.0.0.1"))), (_, _) => false, total, ownerGate = flagOn)(bqSystem) {
    override protected def apiBase: String = apiBaseUrl
    override protected def loadKey(config: BigQuerySourceConfig, ownerId: UserId): Future[Either[String, ServiceAccountKey]] =
      Future.successful(ServiceAccountKey.parse(keyText))
    override protected def accessToken(key: ServiceAccountKey): Future[Either[String, String]] = token
  }

  private def reset(f: Seen => HttpResponse): Unit = { seen.clear(); script = f }
  private def await[A](f: Future[A]): A = Await.result(f, 20.seconds)
  private def fetch(d: BigQueryConnectorDriver, c: BigQuerySourceConfig, max: Int = 100) = await(d.fetch(c, max, ConnectorResolveContext.Owned(caller)))
  private def infer(d: BigQueryConnectorDriver, c: BigQuerySourceConfig) = await(d.inferSchema(c, ConnectorResolveContext.Owned(caller)))

  private val twoRows = rowsOf(rowOf(Some("a"), Some("1")), rowOf(None, Some("2")))
  private val nameN   = schemaOf(field("name", "STRING"), field("n", "INT64", "REQUIRED"))

  /** A query-mode script: dry run says SELECT / `bytes`; the real query answers `schema` and `rows` in one page. */
  private def selectScript(bytes: Long = 10, rows: String = twoRows, schema: String = nameN): Seen => HttpResponse = s =>
    if (s.method == "POST" && s.isDryRun) dryRun(Some("SELECT"), bytes)
    else if (s.method == "POST") jsonOk(s"""{"jobComplete":true,"jobReference":{"projectId":"my-project","jobId":"j1","location":"EU"},"schema":$schema,"rows":$rows,"totalRows":"2"}""")
    else HttpResponse(StatusCodes.NotFound)

  "ServiceAccountKey.parse" should {
    "accept a service-account key and keep only the validated fields" in {
      val k = ServiceAccountKey.parse(validKeyJson).toOption.get
      k.clientEmail shouldBe "sa@my-project.iam.gserviceaccount.com"
      k.toString should not include "PRIVATE KEY"
    }
    "refuse a non-JSON, non-service-account or key-less document without echoing it" in {
      for (bad <- Seq("not json SECRET-TEXT", """{"type":"authorized_user","client_email":"x","private_key":"SECRET-TEXT"}""", """{"type":"service_account","client_email":"x@y","private_key":"SECRET-TEXT"}""")) {
        val r = ServiceAccountKey.parse(bad)
        r.isLeft shouldBe true
        r.left.toOption.get should not include "SECRET-TEXT"
      }
    }
    "refuse a foreign token_uri or universe_domain" in {
      ServiceAccountKey.parse(keyJson(Map("token_uri" -> JsString("http://169.254.169.254/token")))).isLeft shouldBe true
      ServiceAccountKey.parse(keyJson(Map("universe_domain" -> JsString("evil.example")))).isLeft shouldBe true
      ServiceAccountKey.parse(keyJson(Map("token_uri" -> JsString("https://oauth2.googleapis.com/token"), "universe_domain" -> JsString("googleapis.com")))).isRight shouldBe true
    }
  }

  "scopedCredentials" should {
    "request exactly the read-only scope from Google's fixed token endpoint" in {
      val creds = BigQueryConnectorDriver.scopedCredentials(ServiceAccountKey.parse(validKeyJson).toOption.get)
      creds.getScopes.asScala.toSet shouldBe Set("https://www.googleapis.com/auth/cloud-platform.read-only")
      creds.getTokenServerUri.toString shouldBe "https://oauth2.googleapis.com/token"
    }
  }

  "a query-mode read" should {
    "read rows and infer a typed schema with nullability" in {
      reset(selectScript())
      val d = new TestDriver()
      val schema = infer(d, cfg()).toOption.get
      schema.fields.map(f => (f.name, f.dataType, f.nullable)) shouldBe Seq(("name", DataFieldType.StringType, true), ("n", DataFieldType.IntegerType, false))
      val out = fetch(d, cfg()).toOption.get
      out.rows.map(_.asJsObject.fields("n")) shouldBe Vector(JsNumber(1), JsNumber(2))
      out.rows(1).asJsObject.fields("name") shouldBe JsNull
      out.truncated shouldBe false
    }

    "send the billing cap, standard SQL and the location on the real query" in {
      reset(selectScript())
      fetch(new TestDriver(), cfg())
      val real = realQueries.head.json
      real.fields("maximumBytesBilled") shouldBe JsString("1073741824")
      real.fields("useLegacySql") shouldBe JsFalse
      real.fields("location") shouldBe JsString("EU")
      seenList.head.isDryRun shouldBe true
    }

    "refuse DML before any request reaches BigQuery" in {
      reset(selectScript())
      val r = fetch(new TestDriver(), cfg(query = Some("DELETE FROM ds.t WHERE true")))
      r.isLeft shouldBe true
      r.left.toOption.get.toLowerCase should include("read-only")
      seenList shouldBe empty
    }

    "refuse when the dry run does not report SELECT, and run nothing" in {
      for (st <- Seq(Some("SCRIPT"), Some("INSERT"), None)) {
        reset(s => if (s.isDryRun) dryRun(st, 10) else jsonOk("{}"))
        val r = fetch(new TestDriver(), cfg())
        r.left.toOption.get should include("did not confirm a read-only SELECT")
        realQueries shouldBe empty
      }
    }

    "refuse a guard-passing query the dry run reports as a script (layer 2 is authoritative)" in {
      val q = "SELECT x FROM ds.t"
      ReadOnlySqlGuard.check(q, "bigquery") shouldBe Right(())
      reset(s => if (s.isDryRun) dryRun(Some("SCRIPT"), 1) else jsonOk("{}"))
      fetch(new TestDriver(), cfg(query = Some(q))).isLeft shouldBe true
      realQueries shouldBe empty
    }

    "refuse an over-cap estimate naming the estimate and the 1 GiB limit, and run nothing" in {
      reset(s => if (s.isDryRun) dryRun(Some("SELECT"), 5 * GiB) else jsonOk("{}"))
      val msg = fetch(new TestDriver(), cfg()).left.toOption.get
      msg should (include("5") and include("1 GiB"))
      realQueries shouldBe empty
    }

    "refuse when the dry run's byte estimate is absent or unparseable, and run nothing (C101 fails closed)" in {
      val bodies = Seq(
        """{"jobComplete":true,"statementType":"SELECT"}""",
        """{"jobComplete":true,"statementType":"SELECT","totalBytesProcessed":"lots"}""",
        """{"jobComplete":true,"statementType":"SELECT","totalBytesProcessed":12}"""
      )
      for (b <- bodies) {
        reset(s => if (s.isDryRun) jsonOk(b) else jsonOk("{}"))
        val r = fetch(new TestDriver(), cfg())
        withClue(b)(r.left.toOption.get should include("did not report a byte estimate"))
        realQueries shouldBe empty
      }
    }

    // HEL-2321: what a config edit asks for. One request: a dry run, or `tables.get`; never a real query, never a row.
    "describe a stored source by one dry run or one tables.get" in {
      reset(s => jsonOk(s"""{"jobComplete":true,"statementType":"SELECT","totalBytesProcessed":"10","schema":$nameN}"""))
      val d = new TestDriver()
      await(d.describeFor(cfg(), caller.id)).toOption.get.fields.map(_.name) shouldBe Seq("name", "n")
      seenList.map(s => s.method -> s.isDryRun) shouldBe List("POST" -> true)

      reset(_ => jsonOk(s"""{"type":"TABLE","numRows":"42","schema":$nameN}"""))
      val table = await(d.describeFor(cfg(query = None, dataset = Some("ds"), table = Some("t")), caller.id)).toOption.get
      table.observedRowCount shouldBe Some(42L)
      seenList.map(s => s.method -> s.path) shouldBe List("GET" -> "projects/my-project/datasets/ds/tables/t")

      reset(_ => jsonOk("""{"type":"VIEW"}"""))
      await(d.describeFor(cfg(query = None, dataset = Some("ds"), table = Some("v")), caller.id)).left.toOption.get should include("base tables only")
    }

    "accept an estimate of exactly 1 GiB" in {
      reset(selectScript(bytes = GiB))
      fetch(new TestDriver(), cfg()).isRight shouldBe true
    }

    "follow pageToken across pages, pass the location, and report truncation at the cap" in {
      def page(n: Int, token: Option[String]) =
        s"""{"jobComplete":true,"schema":$nameN,"rows":${rowsOf((1 to 40).map(i => rowOf(Some(s"r$n-$i"), Some(i.toString))): _*)},"totalRows":"250"${token.fold("")(t => s""","pageToken":"$t"""")}}"""
      reset(s =>
        if (s.isDryRun) dryRun(Some("SELECT"), 1)
        else if (s.method == "POST") jsonOk(page(1, Some("t2")).replace("""{"jobComplete":true,""", """{"jobComplete":true,"jobReference":{"jobId":"j1","location":"EU"},"""))
        else if (s.query.contains("pageToken=t2")) jsonOk(page(2, Some("t3")))
        else jsonOk(page(3, Some("t4")))
      )
      val out = fetch(new TestDriver(), cfg(), max = 100).toOption.get
      out.rows should have size 100
      out.truncated shouldBe true
      val gets = seenList.filter(_.method == "GET")
      gets should have size 2
      gets.foreach(_.query should include("location=EU"))
      gets.head.path should include("queries/j1")
    }

    "wait out an incomplete job and fail with a timeout message when it never completes" in {
      reset(s =>
        if (s.isDryRun) dryRun(Some("SELECT"), 1)
        else if (s.method == "POST") jsonOk("""{"jobComplete":false,"jobReference":{"jobId":"j1","location":"EU"}}""")
        else jsonOk("""{"jobComplete":false}""")
      )
      val r = fetch(new TestDriver(total = 2.seconds), cfg())
      r.left.toOption.get should include("did not finish within")
    }

    "map every BigQuery type" in {
      val fields = Seq(("i", "INT64"), ("f", "FLOAT64"), ("nu", "NUMERIC"), ("b", "BOOL"), ("ts", "TIMESTAMP"), ("d", "DATE"), ("by", "BYTES"), ("js", "JSON"), ("s", "STRING"), ("nul", "STRING"))
      val schema = schemaOf(fields.map { case (n, t) => field(n, t) }: _*)
      val row = rowOf(Some("42"), Some("1.5"), Some("2.25"), Some("true"), Some("1.7E9"), Some("2024-01-02"), Some("AAEC"), Some("""{"a":1}"""), Some("txt"), None)
      reset(selectScript(rows = rowsOf(row), schema = schema))
      val d = new TestDriver()
      val types = infer(d, cfg()).toOption.get.fields.map(f => f.name -> f.dataType).toMap
      types("i") shouldBe DataFieldType.IntegerType
      types("f") shouldBe DataFieldType.FloatType
      types("nu") shouldBe DataFieldType.FloatType
      types("b") shouldBe DataFieldType.BooleanType
      types("ts") shouldBe DataFieldType.TimestampType
      types("d") shouldBe DataFieldType.StringType
      val r = fetch(d, cfg()).toOption.get.rows.head.asJsObject.fields
      r("i") shouldBe JsNumber(42)
      r("f") shouldBe JsNumber(1.5)
      r("b") shouldBe JsTrue
      r("ts") shouldBe JsString("2023-11-14T22:13:20Z")
      r("by") shouldBe JsString("AAEC")
      r("nul") shouldBe JsNull
    }

    "turn a BigQuery API error into a curated message without the key" in {
      reset(s => if (s.isDryRun) jsonStatus(403, """{"error":{"code":403,"message":"Access Denied: Project my-project","status":"PERMISSION_DENIED"}}""") else jsonOk("{}"))
      val msg = fetch(new TestDriver(), cfg()).left.toOption.get
      msg should not include "PRIVATE KEY"
      msg should not include "test-token"
    }

    "never put the access token in an error text, in query mode or table mode (spec: error text SHALL NOT include an access token)" in {
      val echo401  = jsonStatus(401, """{"error":{"code":401,"message":"Invalid token test-token"}}""")
      val badBody  = jsonOk("<html>not json: Bearer test-token</html>")
      val tableCfg = cfg(query = None, dataset = Some("ds"), table = Some("t"))
      val cases: Seq[(String, BigQuerySourceConfig, HttpResponse)] = Seq(
        ("query 401 on the dry run", cfg(), echo401),
        ("query unparseable 200 on the dry run", cfg(), badBody),
        ("table 401 on tables.get", tableCfg, echo401),
        ("table unparseable 200 on tables.get", tableCfg, badBody)
      )
      for ((label, c, response) <- cases) {
        reset(_ => response)
        val msg = fetch(new TestDriver(), c).left.toOption.get
        withClue(s"$label: $msg")(msg should not include "test-token")
      }
      // a 401 on a later call: the real query, a results page and a data page
      reset(s => if (s.isDryRun) dryRun(Some("SELECT"), 10) else echo401)
      fetch(new TestDriver(), cfg()).left.toOption.get should not include "test-token"
      reset(s => if (s.path.endsWith("/data")) echo401 else jsonOk(s"""{"type":"TABLE","schema":$nameN}"""))
      fetch(new TestDriver(), tableCfg).left.toOption.get should not include "test-token"
    }

    "map a token refusal to an authentication message" in {
      reset(selectScript())
      val msg = fetch(new TestDriver(token = Future.successful(Left("BigQuery authentication failed: Google refused the service-account key"))), cfg()).left.toOption.get
      msg should include("authentication")
      seenList shouldBe empty
    }
  }

  "the real token exchange" should {
    "map Google's 400 invalid_grant to a curated authentication error with no key text" in {
      val transport: HttpTransportFactory = () =>
        new MockHttpTransport.Builder().setLowLevelHttpRequest(new MockLowLevelHttpRequest {
          override def execute(): MockLowLevelHttpResponse =
            new MockLowLevelHttpResponse().setStatusCode(400).setContentType("application/json").setContent("""{"error":"invalid_grant","error_description":"Invalid JWT Signature."}""")
        }).build()
      val d = new BigQueryConnectorDriver(null, (_: String) => Success(Array(InetAddress.getByName("127.0.0.1"))), (_, _) => false, 30.seconds, ownerGate = flagOn)(bqSystem) {
        override protected def apiBase: String = apiBaseUrl
        override protected def loadKey(config: BigQuerySourceConfig, ownerId: UserId) = Future.successful(ServiceAccountKey.parse(validKeyJson))
        override protected def tokenTransport: Option[HttpTransportFactory] = Some(transport)
      }
      reset(selectScript())
      val msg = fetch(d, cfg()).left.toOption.get
      msg should include("authentication")
      msg should not include "PRIVATE KEY"
      msg should not include "Invalid JWT"
      seenList shouldBe empty
    }
  }

  "a table-mode read" should {
    val tableCfg = cfg(query = None, dataset = Some("ds"), table = Some("t"))
    def tableScript(tableType: String = "TABLE", pages: Int = 1): Seen => HttpResponse = s =>
      if (s.path.endsWith("/data")) {
        val tok = if (s.query.contains("pageToken=p2")) None else if (pages > 1) Some("p2") else None
        jsonOk(s"""{"rows":$twoRows,"totalRows":"2"${tok.fold("")(t => s""","pageToken":"$t"""")}}""")
      } else jsonOk(s"""{"type":"$tableType","schema":$nameN}""")

    "read through tables.get and tabledata.list, with no query job" in {
      reset(tableScript())
      val out = fetch(new TestDriver(), tableCfg).toOption.get
      out.rows should have size 2
      seenList.map(_.path) should contain("projects/my-project/datasets/ds/tables/t/data")
      seenList.exists(_.method == "POST") shouldBe false
    }

    "refuse a view or external table with a message pointing at query mode" in {
      reset(tableScript("VIEW"))
      fetch(new TestDriver(), tableCfg).left.toOption.get should (include("base tables") and include("query mode"))
    }

    "name a known non-base type, and never echo an unknown one (it is text from the response)" in {
      reset(tableScript("MATERIALIZED_VIEW"))
      fetch(new TestDriver(), tableCfg).left.toOption.get should include("MATERIALIZED_VIEW")
      val leak = "ya29.SECRET-" + "x" * 500
      reset(tableScript(leak))
      val msg = fetch(new TestDriver(), tableCfg).left.toOption.get
      msg should (include("not a base table") and include("query mode"))
      msg should not include "ya29"
      msg.length should be < 200
    }

    "refuse a dataset or table name that is not a plain identifier, before any request" in {
      reset(tableScript())
      fetch(new TestDriver(), tableCfg.copy(dataset = Some("a/../b"))).isLeft shouldBe true
      seenList shouldBe empty
    }
  }

  "testConnection" should {
    "succeed on a confirmed SELECT dry run, which bills nothing" in {
      reset(selectScript())
      await(new TestDriver().testConnection(cfg(), ConnectorResolveContext.Owned(caller))) shouldBe Right(())
      realQueries shouldBe empty
    }
  }
}
