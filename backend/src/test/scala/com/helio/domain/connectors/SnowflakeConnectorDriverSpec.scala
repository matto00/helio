package com.helio.domain.connectors

import com.helio.domain.engine.SourceReadLimits
import com.helio.domain.features.FeatureFlags
import com.helio.domain.model.{DataFieldType, SnowflakeSourceConfig, UserId}
import org.apache.pekko.http.scaladsl.model.{HttpResponse, StatusCodes, headers}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import java.net.InetAddress
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicInteger
import scala.concurrent.Future
import scala.util.Success

/** HEL-542 D1, D2, D5, D9, D10: what the driver sends, in which order, and what it makes of the answers, against the loopback fake. */
class SnowflakeConnectorDriverSpec extends AnyWordSpec with Matchers with SnowflakeDriverSupport {

  private val owned = ConnectorResolveContext.Owned(caller)

  private def explainOf(q: String) = s"EXPLAIN USING TEXT SELECT * FROM (\n$q\n)"
  private def schemaOf(q: String)  = s"SELECT * FROM (\n$q\n) LIMIT 0"

  private def parameters(s: Seen): Map[String, JsValue] = s.body.fields("parameters").asJsObject.fields

  "a run" should {
    "compile the query with EXPLAIN first, then send it as written without its trailing semicolon" in {
      reset(standard())
      val out = run(new TestDriver(), cfg("SELECT ID, NAME FROM t ORDER BY ID;")).toOption.get
      out.rows shouldBe Vector(JsObject("ID" -> JsNumber(1), "NAME" -> JsString("n1")), JsObject("ID" -> JsNumber(2), "NAME" -> JsString("n2")))
      out.truncated shouldBe false
      seenList.flatMap(_.problem) shouldBe empty
      submits.map(_.statement) shouldBe List(explainOf("SELECT ID, NAME FROM t ORDER BY ID"), "SELECT ID, NAME FROM t ORDER BY ID")
      seenList.map(_.kind) shouldBe List("submit", "poll", "submit", "poll")
      cancels shouldBe empty
    }

    "send warehouse, role, optional database and schema, the time left and the fixed parameters" in {
      reset(standard())
      run(new TestDriver(), cfg(rowCap = Some(50)).copy(database = Some("DB"), schema = Some("PUBLIC")), max = 50)
      for (s <- submits) {
        s.body.fields("warehouse") shouldBe JsString("WH")
        s.body.fields("role") shouldBe JsString("READER")
        s.body.fields("database") shouldBe JsString("DB")
        s.body.fields("schema") shouldBe JsString("PUBLIC")
        val JsNumber(timeout) = s.body.fields("timeout"): @unchecked
        timeout.toInt should (be >= 1 and be <= 30)
        parameters(s) shouldBe Map[String, JsValue](
          "multi_statement_count" -> JsString("1"), "rows_per_resultset" -> JsNumber(51), "client_result_chunk_size" -> JsNumber(16),
          "query_tag" -> JsString("helio"), "date_output_format" -> JsString("YYYY-MM-DD"), "time_output_format" -> JsString("HH24:MI:SS.FF9"),
          "timestamp_output_format" -> JsString("YYYY-MM-DD\"T\"HH24:MI:SS.FF9TZH:TZM"), "timestamp_ltz_output_format" -> JsString("YYYY-MM-DD\"T\"HH24:MI:SS.FF9TZH:TZM"),
          "timestamp_tz_output_format" -> JsString("YYYY-MM-DD\"T\"HH24:MI:SS.FF9TZH:TZM"), "timestamp_ntz_output_format" -> JsString("YYYY-MM-DD\"T\"HH24:MI:SS.FF9")
        )
      }
      reset(standard())
      run(new TestDriver())
      submits.head.body.fields.keySet should (not contain "database" and not contain "schema")
    }

    "treat 202, 429 and 503 of a status request as not finished yet" in {
      val polls = new AtomicInteger()
      reset(standard(s => polls.incrementAndGet() match {
        case 1 => accepted(s.handle)
        case 2 => failure(429, "x", "slow down", s.handle)
        case 3 => failure(503, "x", "busy", s.handle)
        case _ => result(s.handle)
      }))
      run(new TestDriver()).map(_.rows.size) shouldBe Right(2)
      seenList.count(_.kind == "poll") shouldBe 5
      cancels shouldBe empty
    }

    "accept a submit answered with the result at once" in {
      reset(s => Future.successful(result(s.handle)))
      run(new TestDriver()).map(_.rows.size) shouldBe Right(2)
      seenList.map(_.kind) shouldBe List("submit", "submit")
    }

    "read gzip partitions in order and stop once the cap is proven" in {
      def part(n: Int) = gzipped(gzip(s"""{"data":${rowsJson(someRows(n * 10, 10))}}""".getBytes(StandardCharsets.UTF_8)))
      reset(standard(s => s.partition.fold(result(s.handle, rows = someRows(0, 10), partitions = 4))(part)))
      val all = run(new TestDriver(), max = 1000).toOption.get
      all.rows.map(_.asJsObject.fields("ID")) shouldBe (0 until 40).map(JsNumber(_)).toVector
      all.truncated shouldBe false
      seenList.flatMap(_.partition) shouldBe List(1, 2, 3)

      reset(standard(s => s.partition.fold(result(s.handle, rows = someRows(0, 10), partitions = 4))(part)))
      val cut = run(new TestDriver(), cfg(rowCap = Some(15)), max = 15).toOption.get
      cut.rows should have size 15
      cut.truncated shouldBe true
      cut.availableRowCount shouldBe None
      seenList.flatMap(_.partition) shouldBe List(1)
    }

    "report truncation when the query has more rows than the cap" in {
      reset(standard(s => result(s.handle, rows = someRows(0, 101))))
      val out = run(new TestDriver(), cfg(rowCap = Some(100)), max = 100).toOption.get
      out.rows should have size 100
      out.truncated shouldBe true
    }
  }

  "a connection test" should {
    "send only the EXPLAIN" in {
      reset(standard())
      await(new TestDriver().testConnection(cfg(), owned)) shouldBe Right(())
      submits.map(_.statement) shouldBe List(explainOf("SELECT ID, NAME FROM t"))
    }
  }

  "a schema read" should {
    "send only the LIMIT 0 subquery and take the types Snowflake reports" in {
      reset(standard(s => result(s.handle, rows = Nil)))
      val schema = await(new TestDriver().inferSchema(cfg("SELECT ID, NAME FROM t;"), owned)).toOption.get
      schema.fields.map(f => (f.name, f.dataType, f.nullable)) shouldBe Seq(("ID", DataFieldType.IntegerType, false), ("NAME", DataFieldType.StringType, true))
      submits.map(_.statement) shouldBe List(schemaOf("SELECT ID, NAME FROM t"))
    }
  }

  "a preview" should {
    "send the same statements and parameters as a run, and return the first 10 rows" in {
      reset(standard(s => result(s.handle, rows = someRows(0, 25))))
      run(new TestDriver(), cfg(rowCap = Some(100)), max = 100)
      val fromRun = submits.map(s => (s.statement, parameters(s)))
      reset(standard(s => result(s.handle, rows = someRows(0, 25))))
      val preview = await(new TestDriver().preview(cfg(rowCap = Some(100)), caller.id)).toOption.get
      preview.rows should have size 10
      submits.map(s => (s.statement, parameters(s))) shouldBe fromRun
    }

    "give each statement at most the interactive deadline, a run the longer one" in {
      def timeouts = submits.map(_.body.fields("timeout").asInstanceOf[JsNumber].value.toInt)
      val d = new TestDriver()
      reset(standard())
      await(d.preview(cfg(), caller.id))
      timeouts.foreach(_ should be <= 15)
      reset(standard())
      run(d)
      timeouts.head should be > 15
    }
  }

  "read-only enforcement" should {
    "never send the query when Snowflake refuses the compiled form" in {
      reset(standard(s => failure(422, "001003", "SQL compilation error: syntax error", s.handle)))
      val out = run(new TestDriver())
      out.left.toOption.get should include("SQL compilation error")
      submits.map(_.statement) shouldBe List(explainOf("SELECT ID, NAME FROM t"))
      cancels shouldBe empty
    }

    "send nothing and load no key for a query the guard refuses" in {
      reset(standard())
      val d = new TestDriver()
      run(d, cfg("SELECT 1 ->> GRANT ROLE r TO USER u")) shouldBe Left(SnowflakeConnectorDriver.refusedMessage(SnowflakeSqlGuard.ChainMessage))
      seenList shouldBe empty
      d.keyLoads shouldBe 0
    }
  }

  "the flag" should {
    "refuse before the key is read and before any request" in {
      for ((flag, message) <- Seq(Some(false) -> FeatureFlags.SnowflakeSourceOffMessage, None -> SnowflakeConnectorDriver.UnavailableMessage)) {
        reset(standard())
        val d = new TestDriver(flag = flag)
        run(d) shouldBe Left(message)
        await(d.preview(cfg(), caller.id)) shouldBe Left(message)
        await(d.testConnection(cfg(), owned)) shouldBe Left(message)
        d.keyLoads shouldBe 0
        seenList shouldBe empty
      }
    }

    "refuse every read on a driver built without a gate" in {
      reset(standard())
      val d = new SnowflakeConnectorDriver(null)(sfSystem)
      await(d.fetchInUnit(cfg(), 10, caller.id, null)) shouldBe Left(SnowflakeConnectorDriver.UnavailableMessage)
      seenList shouldBe empty
    }
  }

  "a failed read" should {
    def only(reply: Seen => HttpResponse): String = {
      reset(s => Future.successful(reply(s)))
      run(new TestDriver()).left.toOption.get
    }

    "name the sign-in for 401, without the token" in {
      val message = only(s => failure(401, "390144", s"JWT token is invalid: ${s.token}", s.handle))
      message should startWith(SnowflakeConnectorDriver.AuthMessage)
      // A token is longer than the cap on remote text, so a part of it is what would show.
      message should include("[redacted]")
      message should not include submits.head.token.take(40)
      submits should have size 1
    }

    "show Snowflake's error text, bounded, for 422 and 408" in {
      only(s => failure(422, "000904", "invalid identifier 'NOPE'", s.handle)) should include("invalid identifier 'NOPE'")
      only(s => failure(408, "000630", "Statement reached its statement or warehouse timeout", s.handle)) should include("timeout")
      only(s => failure(422, "000904", "x" * 3000, s.handle)).length should be < 700
    }

    "not retry a submit, and not follow a redirect or a URL from a reply" in {
      for (code <- Seq(429, 503)) {
        only(s => failure(code, "x", "busy", s.handle)) should include(code.toString)
        submits should have size 1
      }
      only(_ => HttpResponse(StatusCodes.TemporaryRedirect, headers = List(headers.Location(s"$stubOrigin/elsewhere"))))
      seenList should have size 1
    }

    "refuse a handle that is not a handle, and send it nowhere" in {
      only(_ => accepted("../../x?y=1")) shouldBe SnowflakeMessages.MalformedReply
      seenList should have size 1
    }

    "report an incomplete result as a read limit" in {
      reset(standard(s => jsonReply(resultBody(s.handle, idName, someRows(0, 1), code = "391908"))))
      val message = run(new TestDriver()).left.toOption.get
      message shouldBe SnowflakeMessages.IncompleteMessage
      SourceReadLimits.isLimitError(message) shouldBe true
    }

    "curate a transport failure" in {
      reset(standard())
      run(new TestDriver(origin = "http://127.0.0.1:1")) shouldBe Left(SnowflakeConnectorDriver.UnreachableMessage)
    }
  }

  "the egress guard" should {
    "be asked about the account's host before anything is sent" in {
      reset(standard())
      var asked = Vector.empty[String]
      val d = new SnowflakeConnectorDriver(
        null, _ => Future.successful(Some(true)), h => { asked :+= h; Success(Array(InetAddress.getByName("127.0.0.1"))) }, (_, _) => true
      )(sfSystem) {
        override protected def loadKey(c: SnowflakeSourceConfig, o: UserId): Future[Either[String, SnowflakePrivateKey]] =
          Future.successful(SnowflakePrivateKey.parse(SnowflakeTestKeys.privatePem))
      }
      await(d.fetchInUnit(cfg().copy(account = "MyOrg-Acct_1"), 10, caller.id, null)).isLeft shouldBe true
      asked.distinct shouldBe Vector("myorg-acct-1.snowflakecomputing.com")
      seenList shouldBe empty
    }
  }
}
