package com.helio.domain.connectors

import com.helio.domain.model.{AuthenticatedUser, ConnectorCredentialId, GcsSourceConfig, UserId}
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

/** HEL-564: a loopback Cloud Storage JSON API stub that records every request it sees (method, the path exactly as it arrived, query string and
 *  headers), plus the shared test key and config. Nothing here reaches a real Google endpoint. Test RSA keys are generated at runtime: no key
 *  material is committed. */
trait GcsStub extends BeforeAndAfterAll { this: Suite =>

  protected implicit val gcsSystem: ActorSystem[Nothing] = ActorSystem(Behaviors.empty, "gcs-stub")
  protected implicit val gcsEc: ExecutionContext        = gcsSystem.executionContext

  /** One request the stub saw. `path` is the URI path as the server parsed it, rendered back to its encoded form. */
  final case class Seen(method: String, path: String, query: String, authorization: Option[String]) {
    def isMedia: Boolean    = query.contains("alt=media")
    def isMetadata: Boolean = method == "GET" && !isMedia && path.contains("/o/")
  }

  protected val seen = new ConcurrentLinkedQueue[Seen]()
  @volatile protected var script: Seen => HttpResponse = _ => HttpResponse(StatusCodes.NotFound)
  private var binding: Http.ServerBinding = _
  protected var gcsPort: Int = _

  protected def seenList: List[Seen]  = seen.asScala.toList
  protected def mediaRequests: List[Seen] = seenList.filter(_.isMedia)
  protected def storageBaseUrl: String = s"http://127.0.0.1:$gcsPort/storage/v1/"
  protected def stubOrigin: String     = s"http://127.0.0.1:$gcsPort"

  protected def metadataJson(size: String, generation: String = "77"): HttpResponse =
    HttpResponse(entity = HttpEntity(ContentTypes.`application/json`, s"""{"size":${JsString(size).compactPrint},"generation":${JsString(generation).compactPrint}}"""))
  protected def mediaBytes(text: String): HttpResponse =
    HttpResponse(entity = HttpEntity(ContentTypes.`application/octet-stream`, text.getBytes("UTF-8")))
  protected def status(code: Int, body: String = """{"error":{"message":"UPSTREAM-SECRET-BODY"}}"""): HttpResponse =
    HttpResponse(StatusCodes.custom(code, "x"), entity = HttpEntity(ContentTypes.`application/json`, body))

  /** A script that answers the metadata call for `body` (its byte length as the size) and the media call with `body`. */
  protected def objectScript(body: String, generation: String = "77"): Seen => HttpResponse = s =>
    if (s.isMedia) mediaBytes(body) else metadataJson(body.getBytes("UTF-8").length.toString, generation)

  protected def reset(f: Seen => HttpResponse): Unit = { seen.clear(); script = f }

  override def beforeAll(): Unit = {
    super.beforeAll()
    val handler: HttpRequest => Future[HttpResponse] = req =>
      req.entity.toStrict(5.seconds).map { _ =>
        val s = Seen(req.method.value, req.uri.path.toString, req.uri.rawQueryString.getOrElse(""), req.headers.find(_.is("authorization")).map(_.value))
        seen.add(s)
        script(s)
      }
    binding = Await.result(Http(gcsSystem.classicSystem).newServerAt("127.0.0.1", 0).bind(handler), 10.seconds)
    gcsPort = binding.localAddress.getPort
  }

  override def afterAll(): Unit = {
    Await.result(binding.unbind(), 10.seconds)
    gcsSystem.terminate()
    super.afterAll()
  }

  protected val caller: AuthenticatedUser = AuthenticatedUser(UserId("00000000-0000-0000-0000-000000000009"))

  protected def cfg(
      bucket: String = "my-bucket",
      objectKey: String = "data/a b.csv",
      format: Option[String] = None,
      rowCap: Option[Int] = None
  ): GcsSourceConfig =
    GcsSourceConfig(bucket, objectKey, format, rowCap, ConnectorCredentialId("cred-1"), "sa@my-project.iam.gserviceaccount.com")

  /** A service-account key JSON with a freshly generated RSA key (never committed). */
  protected def keyJson(email: String = "sa@my-project.iam.gserviceaccount.com", extra: Map[String, JsValue] = Map.empty): String = {
    val gen = KeyPairGenerator.getInstance("RSA"); gen.initialize(2048)
    val der = gen.generateKeyPair().getPrivate.getEncoded
    val pem = "-----BEGIN PRIVATE KEY-----\n" + Base64.getMimeEncoder(64, "\n".getBytes).encodeToString(der) + "\n-----END PRIVATE KEY-----\n"
    JsObject(Map[String, JsValue](
      "type"           -> JsString("service_account"),
      "project_id"     -> JsString("my-project"),
      "private_key_id" -> JsString("k1"),
      "private_key"    -> JsString(pem),
      "client_email"   -> JsString(email)
    ) ++ extra).compactPrint
  }

  protected lazy val validKeyJson: String = keyJson()
}
