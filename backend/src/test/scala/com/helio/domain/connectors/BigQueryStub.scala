package com.helio.domain.connectors

import com.helio.domain.model.{AuthenticatedUser, BigQuerySourceConfig, ConnectorCredentialId, UserId}
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.Behaviors
import org.apache.pekko.http.scaladsl.Http
import org.apache.pekko.http.scaladsl.model._
import org.scalatest.{BeforeAndAfterAll, Suite}
import spray.json._

import java.security.KeyPairGenerator
import java.util.Base64
import java.util.concurrent.ConcurrentLinkedQueue
import scala.concurrent.duration._
import scala.concurrent.{Await, ExecutionContext, Future}
import scala.jdk.CollectionConverters._

/** HEL-527: a local BigQuery REST stub plus helpers. Every response body is built from the field names of the v2 discovery document
 *  (`.concertino/runs/HEL-527/evidence/bigquery-discovery-excerpt.json`): QueryResponse (`jobComplete`, `jobReference`, `schema`, `rows`,
 *  `pageToken`, `totalRows`, `statementType`, `totalBytesProcessed`), GetQueryResultsResponse, Table (`type`, `schema`) and TableDataList.
 *  Test RSA keys are generated at runtime (C106): no key material is committed. */
trait BigQueryStub extends BeforeAndAfterAll { this: Suite =>

  protected implicit val bqSystem: ActorSystem[Nothing] = ActorSystem(Behaviors.empty, "bigquery-stub")
  protected implicit val bqEc: ExecutionContext        = bqSystem.executionContext

  /** One request the stub saw: method, path below `/bigquery/v2/`, raw query string and the body text. */
  final case class Seen(method: String, path: String, query: String, body: String) {
    def json: JsObject = if (body.isEmpty) JsObject.empty else body.parseJson.asJsObject
    def isDryRun: Boolean = method == "POST" && json.fields.get("dryRun").contains(JsTrue)
  }

  /** HEL-2252 set-up: the `bigquerySource` flag answered "on" for every owner; a driver built without it refuses every read. */
  protected val flagOn: UserId => Future[Option[Boolean]] = _ => Future.successful(Some(true))

  protected val seen = new ConcurrentLinkedQueue[Seen]()
  @volatile protected var script: Seen => HttpResponse = _ => HttpResponse(StatusCodes.NotFound)
  private var binding: Http.ServerBinding = _
  protected var bqPort: Int = _

  protected def seenList: List[Seen] = seen.asScala.toList
  protected def realQueries: List[Seen] = seenList.filter(s => s.method == "POST" && !s.isDryRun)
  protected def apiBaseUrl: String = s"http://127.0.0.1:$bqPort/bigquery/v2/"

  protected def jsonOk(body: String): HttpResponse = HttpResponse(entity = HttpEntity(ContentTypes.`application/json`, body))
  protected def jsonStatus(code: Int, body: String): HttpResponse =
    HttpResponse(StatusCodes.custom(code, "x"), entity = HttpEntity(ContentTypes.`application/json`, body))

  protected def field(name: String, tpe: String, mode: String = "NULLABLE"): String = s"""{"name":"$name","type":"$tpe","mode":"$mode"}"""
  protected def schemaOf(fields: String*): String = s"""{"fields":[${fields.mkString(",")}]}"""
  protected def rowOf(values: Option[String]*): String =
    values.map(v => v.fold("""{"v":null}""")(s => s"""{"v":${JsString(s).compactPrint}}""")).mkString("""{"f":[""", ",", "]}")
  protected def rowsOf(rows: String*): String = rows.mkString("[", ",", "]")

  /** A dry-run answer: `statementType` and the byte estimate, exactly the fields the discovery document names. */
  protected def dryRun(statementType: Option[String], bytes: Long): HttpResponse =
    jsonOk(JsObject(Map("jobComplete" -> JsTrue, "totalBytesProcessed" -> JsString(bytes.toString)) ++ statementType.map(t => "statementType" -> JsString(t))).compactPrint)

  override def beforeAll(): Unit = {
    super.beforeAll()
    val handler: HttpRequest => Future[HttpResponse] = req =>
      req.entity.toStrict(5.seconds).map { e =>
        val path = req.uri.path.toString.stripPrefix("/bigquery/v2/")
        val s    = Seen(req.method.value, path, req.uri.rawQueryString.getOrElse(""), e.data.utf8String)
        seen.add(s)
        script(s)
      }
    binding = Await.result(Http(bqSystem.classicSystem).newServerAt("127.0.0.1", 0).bind(handler), 10.seconds)
    bqPort = binding.localAddress.getPort
  }

  override def afterAll(): Unit = {
    Await.result(binding.unbind(), 10.seconds)
    bqSystem.terminate()
    super.afterAll()
  }

  protected val caller: AuthenticatedUser = AuthenticatedUser(UserId("00000000-0000-0000-0000-000000000009"))

  protected def cfg(
      query: Option[String] = Some("SELECT name, n FROM ds.t"),
      dataset: Option[String] = None,
      table: Option[String] = None,
      location: Option[String] = Some("EU"),
      rowCap: Option[Int] = None
  ): BigQuerySourceConfig =
    BigQuerySourceConfig("my-project", dataset, table, query, location, rowCap, ConnectorCredentialId("cred-1"), "sa@my-project.iam.gserviceaccount.com")

  /** A service-account key JSON with a freshly generated RSA key (never committed). */
  protected def keyJson(extra: Map[String, JsValue] = Map.empty): String = {
    val gen = KeyPairGenerator.getInstance("RSA"); gen.initialize(2048)
    val der = gen.generateKeyPair().getPrivate.getEncoded
    val pem = "-----BEGIN PRIVATE KEY-----\n" + Base64.getMimeEncoder(64, "\n".getBytes).encodeToString(der) + "\n-----END PRIVATE KEY-----\n"
    JsObject(Map[String, JsValue](
      "type"           -> JsString("service_account"),
      "project_id"     -> JsString("my-project"),
      "private_key_id" -> JsString("k1"),
      "private_key"    -> JsString(pem),
      "client_email"   -> JsString("sa@my-project.iam.gserviceaccount.com")
    ) ++ extra).compactPrint
  }

  protected lazy val validKeyJson: String = keyJson()
}
