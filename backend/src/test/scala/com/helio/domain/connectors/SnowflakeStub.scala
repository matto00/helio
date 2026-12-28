package com.helio.domain.connectors

import com.helio.domain.model.{AuthenticatedUser, ConnectorCredentialId, SnowflakeSourceConfig, UserId}
import com.typesafe.config.ConfigFactory
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.Behaviors
import org.apache.pekko.http.scaladsl.Http
import org.apache.pekko.http.scaladsl.model._
import org.apache.pekko.http.scaladsl.model.headers.{HttpEncodings, `Content-Encoding`}
import org.apache.pekko.stream.scaladsl.Source
import org.apache.pekko.util.ByteString
import org.scalatest.{BeforeAndAfterAll, Suite}
import spray.json._

import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.security.Signature
import java.util.Base64
import java.util.concurrent.{ConcurrentHashMap, ConcurrentLinkedQueue}
import java.util.concurrent.atomic.{AtomicInteger, AtomicLong}
import java.util.zip.GZIPOutputStream
import scala.concurrent.duration._
import scala.concurrent.{Await, ExecutionContext, Future}
import scala.jdk.CollectionConverters._
import scala.util.Try

/** HEL-542: a loopback stand-in for the Snowflake SQL API (nothing here reaches Snowflake; it binds port 0). It refuses, with a `400` naming the
 *  problem, any request that lacks what Snowflake's documentation requires, and verifies the token's signature with the test's PUBLIC key. A spec
 *  sets `script` to what it answers. */
trait SnowflakeStub extends BeforeAndAfterAll { this: Suite =>

  protected implicit val sfSystem: ActorSystem[Nothing] = ActorSystem[Nothing](
    Behaviors.empty[Nothing],
    "snowflake-stub",
    ConfigFactory
      .parseString(
        """pekko.loglevel = DEBUG
          |pekko.loggers = ["org.apache.pekko.event.slf4j.Slf4jLogger"]
          |pekko.logging-filter = "org.apache.pekko.event.slf4j.Slf4jLoggingFilter"""".stripMargin
      )
      .withFallback(ConfigFactory.load())
  )
  protected implicit val sfEc: ExecutionContext = sfSystem.executionContext

  private val serverSystem: ActorSystem[Nothing] = ActorSystem[Nothing](
    Behaviors.empty[Nothing],
    "snowflake-stub-server",
    ConfigFactory.parseString("pekko.loglevel = OFF").withFallback(ConfigFactory.load())
  )

  /** One accepted request. `kind` is `submit`, `poll`, `partition` or `cancel`. */
  case class Seen(kind: String, handle: String, partition: Option[Int], statement: String, body: JsObject, headers: Map[String, String], problem: Option[String],
      requestLine: String = "", contentType: String = "") {
    def isExplain: Boolean = statement.startsWith("EXPLAIN ")
    def token: String      = headers.getOrElse("authorization", "").stripPrefix("Bearer ")
    def text: String       = headers.mkString(" ") + " " + body.compactPrint
  }

  protected val seen = new ConcurrentLinkedQueue[Seen]()
  @volatile protected var script: Seen => Future[HttpResponse] = _ => Future.successful(HttpResponse(StatusCodes.NotFound))
  protected val account = "myorg-account1"
  protected val sfUser  = "helio_svc"

  private var binding: Http.ServerBinding = _
  protected var sfPort: Int               = _
  private val handles                     = new AtomicInteger()
  private val statements                  = new ConcurrentHashMap[String, String]()

  protected def seenList: List[Seen]   = seen.asScala.toList
  protected def submits: List[Seen]    = seenList.filter(_.kind == "submit")
  protected def cancels: List[Seen]    = seenList.filter(_.kind == "cancel")
  protected def stubOrigin: String     = s"http://127.0.0.1:$sfPort"

  protected def clearSeen(): Unit = seen.clear()
  protected def reset(f: Seen => Future[HttpResponse]): Unit = { seen.clear(); script = f }

  // ---- replies -------------------------------------------------------------------------------------------------------------------------------

  protected def jsonReply(body: String, status: StatusCode = StatusCodes.OK): HttpResponse =
    HttpResponse(status, entity = HttpEntity(ContentTypes.`application/json`, body.getBytes(StandardCharsets.UTF_8)))

  protected def column(name: String, tpe: String, nullable: Boolean = true, scale: Int = 0): JsObject =
    JsObject("name" -> JsString(name), "type" -> JsString(tpe), "nullable" -> JsBoolean(nullable), "scale" -> JsNumber(scale), "precision" -> JsNumber(38))

  protected val idName: Seq[JsObject] = Seq(column("ID", "fixed", nullable = false), column("NAME", "text"))

  protected def rowsJson(rows: Seq[Seq[Option[String]]]): String =
    JsArray(rows.map(r => JsArray(r.map(_.fold[JsValue](JsNull)(JsString(_))).toVector)).toVector).compactPrint

  protected def someRows(from: Int, count: Int): Seq[Seq[Option[String]]] = (from until from + count).map(i => Seq(Some(i.toString), Some(s"n$i")))

  protected def resultBody(handle: String, columns: Seq[JsObject], rows: Seq[Seq[Option[String]]], partitions: Int = 1, code: String = "090001"): String = {
    val info = Seq.fill(partitions)("""{"rowCount":1,"uncompressedSize":10}""").mkString(",")
    s"""{"code":"$code","statementHandle":"$handle","resultSetMetaData":{"numRows":${rows.size},"format":"jsonv2","rowType":${JsArray(columns.toVector).compactPrint},"partitionInfo":[$info]},"data":${rowsJson(rows)}}"""
  }

  protected def result(handle: String, columns: Seq[JsObject] = idName, rows: Seq[Seq[Option[String]]] = someRows(1, 2), partitions: Int = 1): HttpResponse =
    jsonReply(resultBody(handle, columns, rows, partitions))

  protected def accepted(handle: String): HttpResponse =
    jsonReply(s"""{"code":"333334","message":"Asynchronous execution in progress.","statementHandle":"$handle","statementStatusUrl":"https://elsewhere.invalid/api/v2/statements/$handle"}""", StatusCodes.Accepted)

  protected def failure(status: Int, code: String, message: String, handle: String = "00000000-ffff"): HttpResponse =
    jsonReply(s"""{"code":"$code","sqlState":"42000","message":${JsString(message).compactPrint},"statementHandle":"$handle"}""", StatusCodes.custom(status, "x"))

  protected def gzip(bytes: Array[Byte]): Array[Byte] = {
    val out = new ByteArrayOutputStream()
    val gz  = new GZIPOutputStream(out)
    gz.write(bytes); gz.close()
    out.toByteArray
  }

  protected def gzipped(bytes: Array[Byte]): HttpResponse =
    HttpResponse(headers = List(`Content-Encoding`(HttpEncodings.gzip)), entity = HttpEntity(ContentTypes.`application/json`, bytes))

  /** A body produced on demand, so a spec can see how much of it was asked for. */
  protected def streamed(pieces: () => Iterator[ByteString], produced: AtomicLong): HttpResponse =
    HttpResponse(entity = HttpEntity.Chunked.fromData(ContentTypes.`application/json`, Source.fromIterator(pieces).map { p => produced.addAndGet(p.length.toLong); p }))

  /** Snowflake's ordinary conversation: every submit is `202`, its first poll is `200`, a cancel is `200`. `answer` is the poll's reply. */
  protected def standard(answer: Seen => HttpResponse = s => result(s.handle)): Seen => Future[HttpResponse] = s =>
    Future.successful(s.kind match {
      case "submit" => accepted(s.handle)
      case "cancel" => jsonReply("""{"code":"000000","message":"ok"}""")
      case _        => answer(s)
    })

  /** The statement a poll or cancel belongs to. */
  protected def statementOf(handle: String): String = statements.getOrDefault(handle, "")

  // ---- the server ----------------------------------------------------------------------------------------------------------------------------

  private def decode(part: String): JsObject = new String(Base64.getUrlDecoder.decode(part), StandardCharsets.UTF_8).parseJson.asJsObject

  private def tokenProblem(token: String): Option[String] = {
    val parts = token.split('.')
    if (parts.length != 3) Some("the token is not a JWT")
    else
      Try {
        val verifier = Signature.getInstance("SHA256withRSA")
        verifier.initVerify(SnowflakeTestKeys.pair.getPublic)
        verifier.update(s"${parts(0)}.${parts(1)}".getBytes(StandardCharsets.US_ASCII))
        val claims = decode(parts(1)).fields
        val who    = s"${account.toUpperCase}.${sfUser.toUpperCase}"
        val JsNumber(iat) = claims("iat"): @unchecked
        val JsNumber(exp) = claims("exp"): @unchecked
        if (!verifier.verify(Base64.getUrlDecoder.decode(parts(2)))) Some("bad signature")
        else if (claims("sub") != JsString(who)) Some(s"bad sub ${claims("sub")}")
        else if (claims("iss") != JsString(s"$who.${SnowflakeTestKeys.fingerprint(SnowflakeTestKeys.pair.getPublic)}")) Some("bad iss")
        else if (exp - iat > 300 || exp.toLong <= System.currentTimeMillis() / 1000) Some("bad lifetime")
        else None
      }.getOrElse(Some("unreadable token"))
  }

  private val Handle = """/api/v2/statements/([0-9a-f\-]+)""".r
  private val Cancel = """/api/v2/statements/([0-9a-f\-]+)/cancel""".r

  /** The SQL API reference's types: `rows_per_resultset` and `client_result_chunk_size` are integers, the rest sent here are strings. */
  private val IntegerParameters = Set("rows_per_resultset", "client_result_chunk_size")

  private def mistyped(parameters: Map[String, JsValue]): Seq[String] =
    parameters.toSeq.collect {
      case (name, value) if IntegerParameters.contains(name) && !value.isInstanceOf[JsNumber] => name
      case (name, value) if !IntegerParameters.contains(name) && !value.isInstanceOf[JsString] => name
    }.sorted

  private def submitProblem(req: HttpRequest, body: JsObject): Option[String] = {
    val f = body.fields
    val parameters = f.get("parameters").collect { case o: JsObject => o.fields }.getOrElse(Map.empty[String, JsValue])
    val missing = Seq("statement", "timeout", "warehouse", "role", "parameters").filterNot(f.contains) ++
      Seq(
        "multi_statement_count", "rows_per_resultset", "client_result_chunk_size", "query_tag", "date_output_format", "time_output_format",
        "timestamp_output_format", "timestamp_ltz_output_format", "timestamp_ntz_output_format", "timestamp_tz_output_format"
      ).filterNot(parameters.contains)
    if (req.uri.query().get("async") != Some("true")) Some("async=true is missing")
    else if (missing.nonEmpty) Some(s"missing ${missing.mkString(",")}")
    else if (parameters("multi_statement_count") != JsString("1")) Some("multi_statement_count is not the string 1")
    else if (mistyped(parameters).nonEmpty) Some(s"wrong JSON type: ${mistyped(parameters).mkString(",")}")
    else if (!f.get("timeout").exists { case JsNumber(n) => n >= 1; case _ => false }) Some("timeout is not at least 1")
    else None
  }

  /** `contentType` is the request's `Content-Type`, which the server model keeps on the entity; every request must name `application/json`. */
  private def commonProblem(headers: Map[String, String], contentType: String): Option[String] =
    if (!contentType.equalsIgnoreCase("application/json")) Some("Content-Type is not application/json")
    else if (!headers.get("authorization").exists(_.startsWith("Bearer "))) Some("Authorization is missing")
    else if (!headers.get("x-snowflake-authorization-token-type").contains("KEYPAIR_JWT")) Some("token type is missing")
    else if (!headers.get("accept").exists(_.contains("application/json"))) Some("Accept is missing")
    else if (!headers.get("user-agent").exists(_.toLowerCase.startsWith("helio"))) Some("User-Agent is missing")
    else tokenProblem(headers("authorization").stripPrefix("Bearer "))

  override def beforeAll(): Unit = {
    super.beforeAll()
    // Generated before any read's clock starts: a 2,048-bit key can take longer than a short deadline on a small machine.
    SnowflakeTestKeys.privatePem
    val handler: HttpRequest => Future[HttpResponse] = req =>
      req.entity.toStrict(5.seconds).flatMap { entity =>
        val headers = req.headers.map(h => h.lowercaseName -> h.value).toMap
        val body    = Try(entity.data.utf8String.parseJson.asJsObject).getOrElse(JsObject.empty)
        val path    = req.uri.path.toString
        val media   = entity.contentType.mediaType.toString
        val seenOne: Option[Seen] = (req.method.value, path) match {
          case ("POST", "/api/v2/statements") =>
            val handle    = f"01a2b3c4-${handles.incrementAndGet()}%08x"
            val statement = body.fields.get("statement").collect { case JsString(s) => s }.getOrElse("")
            statements.put(handle, statement)
            Some(Seen("submit", handle, None, statement, body, headers, commonProblem(headers, media).orElse(submitProblem(req, body))))
          case ("POST", Cancel(h)) => Some(Seen("cancel", h, None, statementOf(h), body, headers, commonProblem(headers, media)))
          case ("GET", Handle(h)) =>
            val partition = req.uri.query().get("partition").map(_.toInt)
            Some(Seen(if (partition.isDefined) "partition" else "poll", h, partition, statementOf(h), body, headers, commonProblem(headers, media)))
          case _ => None
        }
        seenOne match {
          case None => Future.successful(HttpResponse(StatusCodes.NotFound))
          case Some(s) =>
            seen.add(s.copy(requestLine = s"${req.method.value} $path", contentType = media))
            s.problem.fold(script(s))(p => Future.successful(failure(400, "399999", s"stub: $p")))
        }
      }
    binding = Await.result(Http(serverSystem.classicSystem).newServerAt("127.0.0.1", 0).bind(handler), 10.seconds)
    sfPort = binding.localAddress.getPort
  }

  override def afterAll(): Unit = {
    Await.result(binding.unbind(), 10.seconds)
    sfSystem.terminate()
    serverSystem.terminate()
    super.afterAll()
  }

  protected val caller: AuthenticatedUser = AuthenticatedUser(UserId("00000000-0000-0000-0000-000000000009"))

  protected def cfg(query: String = "SELECT ID, NAME FROM t", rowCap: Option[Int] = None): SnowflakeSourceConfig =
    SnowflakeSourceConfig(account, sfUser, "WH", "READER", query, None, None, rowCap, "SHA256:x", ConnectorCredentialId("cred-1"))
}
